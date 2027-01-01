package io.koraframework.database.symbol.processor.cassandra

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.database.symbol.processor.DbEntityReader
import io.koraframework.database.symbol.processor.EmbeddedCollectionAggregator
import io.koraframework.database.symbol.processor.cassandra.extension.CassandraTypesExtension
import io.koraframework.database.symbol.processor.model.DbEntity
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.generatedClass

class CassandraEntityGenerator(val codeGenerator: CodeGenerator) {
    private val aggregator = EmbeddedCollectionAggregator("Cassandra", CassandraTypes.resultSetMapper)
    private val entityReader = DbEntityReader(
        CassandraTypes.rowColumnMapper,
        { CodeBlock.of("%N.apply(_row, _idx_%L)", it.mapperFieldName, it.fieldName) },
        { CassandraNativeTypes.findNativeType(it.type.toTypeName())?.extract("_row", CodeBlock.of("_idx_%L", it.fieldName)) },
        { fd, _ ->
            CodeBlock.builder().controlFlow("if (_row.isNull(%N) || %N == null)", "_idx_${fd.fieldName}", fd.fieldName) {
                if (fd.isNullable) {
                    addStatement("%N = null", fd.fieldName)
                } else {
                    addStatement("throw %T(%S)", NullPointerException::class.asClassName(), "Required field ${fd.columnName} is not nullable but row has null")
                }
            }
                .build()
        }
    )

    fun generateResultSetMapper(entity: DbEntity, aggregating: Boolean) {
        val rowType = entity.type
        val mapperName = rowType.resultSetMapperClassName()
        val packageName = rowType.declaration.packageName.asString()
        val entityTypeName = entity.type.toTypeName();
        val type = TypeSpec.classBuilder(mapperName)
            .generated(CassandraTypesExtension::class)
            .addSuperinterface(CassandraTypes.resultSetMapper.parameterizedBy(entityTypeName))

        val constructor = FunSpec.constructorBuilder()
        val apply = FunSpec.builder("apply")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("_rs", CassandraTypes.resultSet)
            .returns(entityTypeName.copy(nullable = true))
        if (entity.hasEmbeddedCollection) {
            apply.addCode(aggregateRows(entity, type, constructor))
            apply.addStatement("return _result.firstOrNull()")
        } else {
            apply.addStatement("val _it = _rs.iterator()")
            apply.controlFlow("if (!_it.hasNext())") {
                apply.addStatement("return null")
            }
            apply.addStatement("val _row = _it.next()")
            apply.addCode(parseIndexes(entity, "_rs"))
            val read = this.entityReader.readEntity("_result", entity)
            read.enrich(type, constructor)
            apply.addCode(read.block)
            // todo throw exception on more than one row
            apply.addStatement("return _result")
        }


        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(packageName, type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.classDeclaration.containingFile))
    }

    fun generateListResultSetMapper(entity: DbEntity, aggregating: Boolean) {
        val rowType = entity.type
        val mapperName = rowType.listResultSetMapperClassName()
        val packageName = rowType.declaration.packageName.asString()
        val entityTypeName = entity.type.toTypeName();
        val listType = List::class.asClassName().parameterizedBy(entityTypeName)
        val type = TypeSpec.classBuilder(mapperName)
            .generated(CassandraTypesExtension::class)
            .addSuperinterface(CassandraTypes.resultSetMapper.parameterizedBy(listType))

        val constructor = FunSpec.constructorBuilder()
        val apply = FunSpec.builder("apply")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("_rs", CassandraTypes.resultSet)
            .returns(listType)
        if (entity.hasEmbeddedCollection) {
            apply.addCode(aggregateRows(entity, type, constructor))
        } else {
            apply.addStatement("val _it = _rs.iterator()")
            apply.controlFlow("if (!_it.hasNext())") {
                apply.addStatement("return listOf()")
            }
            apply.addCode(parseIndexes(entity, "_rs"))
            apply.addCode("val _result = %T<%T>(_rs.availableWithoutFetching)\n", ArrayList::class, entityTypeName)
            val read = this.entityReader.readEntity("_mappedRow", entity)
            read.enrich(type, constructor)
            apply.beginControlFlow("for (_row in _it)")
            apply.addCode(read.block)
            apply.addCode("_result.add(_mappedRow)\n")
            apply.endControlFlow()
        }

        apply.addCode("return _result\n")


        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(packageName, type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.classDeclaration.containingFile))
    }

    fun generateRowMapper(entity: DbEntity, aggregating: Boolean) {
        val mapperName = entity.type.rowMapperClassName()
        val type = TypeSpec.classBuilder(mapperName)
            .generated(CassandraTypesExtension::class)
            .addSuperinterface(CassandraTypes.rowMapper.parameterizedBy(entity.type.toTypeName()))

        val constructor = FunSpec.constructorBuilder()
        val apply = FunSpec.builder("apply")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("_row", CassandraTypes.row)
            .returns(entity.type.toTypeName())

        val read = this.entityReader.readEntity("_result", entity)
        read.enrich(type, constructor)
        apply.addCode(parseIndexes(entity, "_row"))
        apply.addCode(read.block)
        apply.addCode("return _result\n")

        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(entity.classDeclaration.packageName.asString(), type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.classDeclaration.containingFile))
    }

    private fun aggregateRows(entity: DbEntity, type: TypeSpec.Builder, constructor: FunSpec.Builder): CodeBlock {
        val read = this.entityReader.readEntity("_mappedRow", entity)
        read.enrich(type, constructor)
        val readRow = CodeBlock.builder().add(parseIndexes(entity, "_row")).add(read.block).build()
        return aggregator.aggregateRows(entity, "for (_row in _rs) {", readRow, "_mappedRow", "}")
    }

    private fun parseIndexes(entity: DbEntity, rsName: String): CodeBlock {
        val cb = CodeBlock.builder()
        for (field in entity.columns) {
            cb.add("val %N = %N.columnDefinitions.firstIndexOf(%S)\n", "_idx_${field.variableName}", rsName, field.columnName)
        }
        return cb.build()
    }

    companion object {
        fun KSType.rowMapperClassName() = ClassName(this.declaration.packageName.asString(), this.declaration.generatedClass(CassandraTypes.rowMapper))
        fun KSType.resultSetMapperClassName() = ClassName(this.declaration.packageName.asString(), this.declaration.generatedClass(CassandraTypes.resultSetMapper))
        fun KSType.listResultSetMapperClassName() = ClassName(this.declaration.packageName.asString(), this.declaration.generatedClass("ListCassandraResultSetMapper"))
    }
}
