package io.koraframework.database.symbol.processor.cassandra

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.database.symbol.processor.DbEntityReader
import io.koraframework.database.symbol.processor.cassandra.extension.CassandraTypesExtension
import io.koraframework.database.symbol.processor.model.DbEntity
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.generatedClass

class CassandraEntityGenerator(val codeGenerator: CodeGenerator) {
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
        val entityTypeName = entity.type.toTypeName();
        val type = mapperBuilder(mapperName, CassandraTypes.resultSetMapper, entityTypeName)

        val constructor = FunSpec.constructorBuilder()
        val apply = applyBuilder(entityTypeName.copy(nullable = true))
            .addParameter("_rs", CassandraTypes.resultSet)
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

        writeMapper(mapperName, entity, type, constructor, apply, aggregating)
    }

    fun generateListResultSetMapper(entity: DbEntity, aggregating: Boolean) {
        val rowType = entity.type
        val mapperName = rowType.listResultSetMapperClassName()
        val entityTypeName = entity.type.toTypeName();
        val listType = List::class.asClassName().parameterizedBy(entityTypeName)
        val type = mapperBuilder(mapperName, CassandraTypes.resultSetMapper, listType)

        val constructor = FunSpec.constructorBuilder()
        val apply = applyBuilder(listType)
            .addParameter("_rs", CassandraTypes.resultSet)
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

        apply.addCode("return _result\n")

        writeMapper(mapperName, entity, type, constructor, apply, aggregating)
    }

    fun generateRowMapper(entity: DbEntity, aggregating: Boolean) {
        val mapperName = entity.type.rowMapperClassName()
        val type = mapperBuilder(mapperName, CassandraTypes.rowMapper, entity.type.toTypeName())

        val constructor = FunSpec.constructorBuilder()
        val apply = applyBuilder(entity.type.toTypeName())
            .addParameter("_row", CassandraTypes.row)

        val read = this.entityReader.readEntity("_result", entity)
        read.enrich(type, constructor)
        apply.addCode(parseIndexes(entity, "_row"))
        apply.addCode(read.block)
        apply.addCode("return _result\n")

        writeMapper(mapperName, entity, type, constructor, apply, aggregating)
    }

    private fun mapperBuilder(mapperName: ClassName, mapperInterface: ClassName, mappedType: TypeName) = TypeSpec.classBuilder(mapperName)
        .generated(CassandraTypesExtension::class)
        .addSuperinterface(mapperInterface.parameterizedBy(mappedType))

    private fun applyBuilder(returnType: TypeName) = FunSpec.builder("apply")
        .addModifiers(KModifier.OVERRIDE)
        .returns(returnType)

    private fun writeMapper(mapperName: ClassName, entity: DbEntity, type: TypeSpec.Builder, constructor: FunSpec.Builder, apply: FunSpec.Builder, aggregating: Boolean) {
        type.primaryConstructor(constructor.build())
        type.addFunction(apply.build())

        FileSpec.get(mapperName.packageName, type.build()).writeTo(codeGenerator, aggregating, listOfNotNull(entity.classDeclaration.containingFile))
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
