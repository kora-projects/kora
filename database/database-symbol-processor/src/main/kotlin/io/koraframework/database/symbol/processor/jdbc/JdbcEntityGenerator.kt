package io.koraframework.database.symbol.processor.jdbc

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.symbol.KSDeclaration
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.database.symbol.processor.DbEntityReader
import io.koraframework.database.symbol.processor.EmbeddedCollectionAggregator
import io.koraframework.database.symbol.processor.jdbc.extension.JdbcTypesExtension
import io.koraframework.database.symbol.processor.model.DbEntity
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.generatedClass

class JdbcEntityGenerator(val codeGenerator: CodeGenerator) {
    private val aggregator = EmbeddedCollectionAggregator("JDBC", JdbcTypes.jdbcResultSetMapper)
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
        apply.addCode(aggregator.aggregateRows(entity, "do {", read.block, "_row", "} while(_rs.next())"))
        apply.addCode(returnResult)

        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(mapperName.packageName, type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.type.declaration.containingFile))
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
}
