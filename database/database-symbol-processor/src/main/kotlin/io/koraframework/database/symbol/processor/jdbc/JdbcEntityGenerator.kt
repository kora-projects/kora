package io.koraframework.database.symbol.processor.jdbc

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.symbol.KSDeclaration
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.database.symbol.processor.DbEntityReader
import io.koraframework.database.symbol.processor.jdbc.extension.JdbcTypesExtension
import io.koraframework.database.symbol.processor.model.DbEntity
import io.koraframework.ksp.common.CommonClassNames.isSet
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.generatedClass
import io.koraframework.ksp.common.exception.ProcessingErrorException

class JdbcEntityGenerator(val codeGenerator: CodeGenerator) {
    private val entityReader = DbEntityReader(
        JdbcTypes.jdbcResultColumnMapper,
        { CodeBlock.of("%N.apply(_rs, _idx_%L)", it.mapperFieldName, it.fieldName) },
        { JdbcNativeTypes.findNativeType(it.type.toTypeName())?.extract("_rs", CodeBlock.of("_idx_%L", it.fieldName)) },
        { fd, checkWasNull ->
            when {
                // the column mapper owns SQL NULL handling, only a null it returns is checked
                !checkWasNull && fd.isNullable -> CodeBlock.of("")
                !checkWasNull -> CodeBlock.builder().controlFlow("if (%N == null)", fd.fieldName) {
                    addStatement("throw %T(%S)", NullPointerException::class.asClassName(), "Required field ${fd.columnName} is not nullable but row has null")
                }
                    .build()

                else -> CodeBlock.builder().controlFlow("if (_rs.wasNull() || %N == null)", fd.fieldName) {
                    if (fd.isNullable) {
                        addStatement("%N = null", fd.fieldName)
                    } else {
                        addStatement("throw %T(%S)", NullPointerException::class.asClassName(), "Required field ${fd.columnName} is not nullable but row has null")
                    }
                }
                    .build()
            }
        }
    )

    companion object {
        fun KSDeclaration.listResultSetMapperName() = ClassName(packageName.asString(), generatedClass("ListJdbcResultSetMapper"))
        fun KSDeclaration.resultSetMapperName() = ClassName(packageName.asString(), generatedClass(JdbcTypes.jdbcResultSetMapper))
        fun KSDeclaration.rowMapperName() = ClassName(packageName.asString(), generatedClass(JdbcTypes.jdbcRowMapper))
    }


    fun generateListResultSetMapper(entity: DbEntity, aggregating: Boolean) {
        if (entity.hasEmbeddedCollection) {
            generateAggregatingListResultSetMapper(entity, aggregating)
            return
        }

        val mapperName = entity.type.declaration.listResultSetMapperName()
        val entityTypeName = entity.type.toTypeName().copy(false)
        val resultTypeName = List::class.asClassName().parameterizedBy(entityTypeName)
        val type = TypeSpec.classBuilder(mapperName)
            .addOriginatingKSFile(entity.classDeclaration)
            .generated(JdbcTypesExtension::class)
            .addSuperinterface(JdbcTypes.jdbcResultSetMapper.parameterizedBy(resultTypeName))

        val constructor = FunSpec.constructorBuilder()
        val apply = FunSpec.builder("apply")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("_rs", JdbcTypes.resultSet)
            .returns(resultTypeName)
        apply.controlFlow("if (!_rs.next())") {
            addStatement("return listOf()")
        }
        val read = this.entityReader.readEntity("_row", entity)
        read.enrich(type, constructor)
        apply.addCode(parseIndexes(entity, "_rs"))
        apply.addStatement("val _result = ArrayList<%T>()", entityTypeName)
        apply.addCode(
            CodeBlock.builder()
                .add("do {").indent().add("\n")
                .add(read.block)
                .add("_result.add(_row)")
                .unindent().add("\n} while(_rs.next())\n")
                .build()
        )
        apply.addStatement("return _result")


        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(mapperName.packageName, type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.type.declaration.containingFile))
    }

    private fun generateAggregatingListResultSetMapper(entity: DbEntity, aggregating: Boolean) {
        val resultTypeName = List::class.asClassName().parameterizedBy(entity.type.toTypeName().copy(false))
        generateAggregatingResultSetMapper(
            entity,
            entity.type.declaration.listResultSetMapperName(),
            resultTypeName,
            resultTypeName,
            CodeBlock.of("return listOf()\n"),
            CodeBlock.of("return _result\n"),
            aggregating
        )
    }

    private fun generateAggregatingResultSetMapper(
        entity: DbEntity,
        mapperName: ClassName,
        resultTypeName: TypeName,
        returnTypeName: TypeName,
        emptyResult: CodeBlock,
        returnResult: CodeBlock,
        aggregating: Boolean
    ) {
        val collections = entity.embeddedCollections
        if (collections.size != 1) {
            val errorElement = collections.getOrNull(1)?.property ?: entity.rootErrorElement
            throw ProcessingErrorException(embeddedCollectionCountError(entity, collections.size), errorElement)
        }
        val rootIdColumns = entity.rootIdColumns
        if (rootIdColumns.isEmpty()) {
            throw ProcessingErrorException(missingRootIdError(entity), entity.rootErrorElement)
        }
        val collection = collections[0]
        val entityTypeName = entity.type.toTypeName().copy(false)
        val type = TypeSpec.classBuilder(mapperName)
            .addOriginatingKSFile(entity.classDeclaration)
            .generated(JdbcTypesExtension::class)
            .addSuperinterface(JdbcTypes.jdbcResultSetMapper.parameterizedBy(resultTypeName))

        val constructor = FunSpec.constructorBuilder()
        val apply = FunSpec.builder("apply")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("_rs", JdbcTypes.resultSet)
            .returns(returnTypeName)
        apply.controlFlow("if (!_rs.next())") {
            addCode(emptyResult)
        }
        val read = this.entityReader.readEntity("_row", entity)
        read.enrich(type, constructor)
        apply.addCode(parseIndexes(entity, "_rs"))
        apply.addStatement("val _result = ArrayList<%T>()", entityTypeName)
        // a single root id is the key itself, several ids are wrapped into a list
        val singleId = rootIdColumns.singleOrNull()
        val keyTypeName = singleId?.type?.toTypeName()?.copy(true) ?: List::class.asClassName().parameterizedBy(ANY.copy(true))
        apply.addStatement("val _index = LinkedHashMap<%T, %T>()", keyTypeName, entityTypeName)
        apply.addCode(
            CodeBlock.builder()
                .add("do {").indent().add("\n")
                .add(read.block)
                .add(
                    if (singleId != null) CodeBlock.of("val _key = %N\n", singleId.variableName)
                    else CodeBlock.of("val _key = listOf<Any?>(%L)\n", rootIdColumns.map { CodeBlock.of("%N", it.variableName) }.joinToCode(", "))
                )
                .add("val _existing = _index[_key]\n")
                .add("if (_existing == null) {").indent().add("\n")
                .add("_index[_key] = _row\n")
                .add("_result.add(_row)\n")
                .unindent().add("} else {").indent().add("\n")
                .add(mergeCollection(collection))
                .unindent().add("}\n")
                .unindent().add("} while(_rs.next())\n")
                .build()
        )
        apply.addCode(returnResult)

        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(mapperName.packageName, type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.type.declaration.containingFile))
    }

    private fun mergeCollection(collection: DbEntity.EmbeddedCollectionEntityField): CodeBlock {
        val name = collection.property.simpleName.asString()
        val elementTypeName = collection.elementType.toTypeName()
        val mutable = if (collection.type.isSet()) MUTABLE_SET else MUTABLE_LIST
        val existing = if (collection.type.toTypeName() == mutable.parameterizedBy(elementTypeName)) {
            CodeBlock.of("_existing.%N", name)
        } else {
            CodeBlock.of("(_existing.%N as %L<%T>)", name, mutable.simpleName, elementTypeName)
        }
        return CodeBlock.of("%L.addAll(_row.%N%L)\n", existing, name, if (collection.type.isMarkedNullable) "!!" else "")
    }

    fun generateResultSetMapper(entity: DbEntity, aggregating: Boolean) {
        val mapperName = entity.type.declaration.resultSetMapperName()
        val entityTypeName = entity.type.toTypeName().copy(false)
        if (entity.hasEmbeddedCollection) {
            generateAggregatingResultSetMapper(
                entity,
                mapperName,
                entityTypeName,
                entityTypeName.copy(true),
                CodeBlock.of("return null\n"),
                CodeBlock.builder()
                    .controlFlow("if (_result.size > 1)") {
                        addStatement("throw IllegalStateException(%S)", "ResultSet was expected to return zero or one root entity but got two or more")
                    }
                    .addStatement("return _result[0]")
                    .build(),
                aggregating
            )
            return
        }
        val type = TypeSpec.classBuilder(mapperName)
            .addOriginatingKSFile(entity.classDeclaration)
            .generated(JdbcTypesExtension::class)
            .addSuperinterface(JdbcTypes.jdbcResultSetMapper.parameterizedBy(entityTypeName))

        val constructor = FunSpec.constructorBuilder()
        val apply = FunSpec.builder("apply")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("_rs", JdbcTypes.resultSet)
            .returns(entityTypeName.copy(true))

        apply.controlFlow("if (!_rs.next())") {
            addStatement("return null")
        }

        val read = this.entityReader.readEntity("_result", entity)
        read.enrich(type, constructor)
        apply.addCode(parseIndexes(entity, "_rs"))
        apply.addCode(read.block)
        apply.controlFlow("if (_rs.next())") {
            apply.addStatement("throw IllegalStateException(%S)", "ResultSet was expected to return zero or one row but got two or more")
        }
        apply.addStatement("return _result")


        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(mapperName.packageName, type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.type.declaration.containingFile))
    }

    fun generateRowMapper(entity: DbEntity, aggregating: Boolean) {
        val mapperName = entity.type.declaration.rowMapperName()
        val entityTypeName = entity.type.toTypeName()
        val type = TypeSpec.classBuilder(mapperName)
            .addOriginatingKSFile(entity.classDeclaration)
            .generated(JdbcTypesExtension::class)
            .addSuperinterface(JdbcTypes.jdbcRowMapper.parameterizedBy(entityTypeName))

        val constructor = FunSpec.constructorBuilder()
        val apply = FunSpec.builder("apply")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("_rs", JdbcTypes.resultSet)
            .returns(entityTypeName)

        val read = this.entityReader.readEntity("_result", entity)
        read.enrich(type, constructor)
        if (entity.type.isMarkedNullable) {
            apply.controlFlow("if (!_rs.next())") {
                addStatement("return null")
            }
        }
        apply.addCode(parseIndexes(entity, "_rs"))
        apply.addCode(read.block)
        apply.addStatement("return _result")


        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(mapperName.packageName, type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.type.declaration.containingFile))
    }

    private fun parseIndexes(entity: DbEntity, rsName: String): CodeBlock {
        val cb = CodeBlock.builder()
        for (field in entity.columns) {
            cb.add("val _idx_%L = %N.findColumn(%S);\n", field.variableName, rsName, field.columnName)
        }
        return cb.build()
    }

    private fun embeddedCollectionCountError(entity: DbEntity, collectionCount: Int): String {
        return """
            Invalid JDBC one-to-many entity mapper for `${entity.classDeclaration.qualifiedName?.asString()}`.

            `JdbcResultSetMapper<List<${entity.classDeclaration.simpleName.asString()}>>` supports exactly one `@Embedded` collection field, but found $collectionCount.
            Multiple collection joins cannot be safely aggregated into a single result shape.

            Fix: keep one `@Embedded` collection in this entity, split the query into separate repository methods, or map the result manually with a custom mapper.
        """.trimIndent()
    }

    private fun missingRootIdError(entity: DbEntity): String {
        return """
            Invalid JDBC one-to-many entity mapper for `${entity.classDeclaration.qualifiedName?.asString()}`.

            The root entity must have an `@Id` column outside the embedded collection.
            Root fields: ${entity.rootFieldsDescription}

            Fix: add `@Id` to one of the root fields, or to a field inside an embedded root object.
            Do not put the only `@Id` on the `@Embedded` collection element.
        """.trimIndent()
    }
}
