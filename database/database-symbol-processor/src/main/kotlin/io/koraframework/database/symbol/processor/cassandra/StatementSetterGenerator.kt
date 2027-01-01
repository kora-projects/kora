package io.koraframework.database.symbol.processor.cassandra

import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.database.symbol.processor.QueryWithParameters
import io.koraframework.database.symbol.processor.model.QueryParameter
import io.koraframework.ksp.common.FieldFactory
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.MappingData
import io.koraframework.ksp.common.parseMappingData

object StatementSetterGenerator {
    fun CodeBlock.Builder.setPreparedStatementParams(
        queryWithParameters: QueryWithParameters,
        parameters: List<QueryParameter>,
        batchParam: QueryParameter?,
        parameterMappers: FieldFactory
    ) {
        if (batchParam != null) {
            addStatement("val _batch = %T.builder(%T.UNLOGGED)", CassandraTypes.batchStatement, CassandraTypes.defaultBatchType)
            beginControlFlow("for (_i in 0 until %N.size)", batchParam.name)
            add("val _param_%L = %N[_i]\n", batchParam.name, batchParam.name)
        }
        for (i in parameters.indices) {
            var parameter = parameters[i]
            if (parameter is QueryParameter.ConnectionParameter) {
                continue
            }
            var parameterName = parameter.name
            if (parameter is QueryParameter.BatchParameter) {
                parameter = parameter.parameter
                parameterName = "_param_${parameter.name}"
            }
            if (parameter is QueryParameter.SimpleParameter) {
                val sqlParameter = queryWithParameters.find(i)!!
                val isNullable = parameter.type.isMarkedNullable
                if (isNullable) {
                    beginNullCheck(CodeBlock.of("%N", parameterName), sqlParameter.sqlIndexes)
                }
                val mapping = parameter.variable.parseMappingData().getMapping(CassandraTypes.parameterColumnMapper)
                val variableName = CodeBlock.of("%N", parameter.variable.name!!.asString())
                bindColumn(parameter.type, mapping, parameter.variable, CodeBlock.of("%N", parameterName), variableName, sqlParameter.sqlIndexes, parameterMappers)
                if (isNullable) {
                    endControlFlow();
                }
            }
            if (parameter is QueryParameter.EntityParameter) {
                for (field in parameter.entity.columns) {
                    val parameterNullable = parameter.type.isMarkedNullable
                    val fieldNullable = field.isNullable
                    val sqlParameter = queryWithParameters.find(field.queryParameterName(parameter.name))
                    if (sqlParameter == null || sqlParameter.sqlIndexes.isEmpty()) {
                        continue
                    }

                    add("%N", parameterName)
                    if (parameterNullable) add("?")
                    controlFlow(".%L.let {", field.accessor(parameterNullable || fieldNullable)) {
                        if (parameterNullable || fieldNullable) {
                            beginNullCheck(CodeBlock.of("it"), sqlParameter.sqlIndexes)
                        }
                        val mapping = field.mapping.getMapping(CassandraTypes.parameterColumnMapper)
                        bindColumn(field.type, mapping, field.property, CodeBlock.of("it"), CodeBlock.of("it"), sqlParameter.sqlIndexes, parameterMappers)
                        if (parameterNullable || fieldNullable) {
                            endControlFlow()
                        }
                    }
                }

                val parameterNullable = parameter.type.isMarkedNullable
                val sqlParameter = queryWithParameters.find(parameter.name)
                if (sqlParameter == null || sqlParameter.sqlIndexes.isEmpty()) {
                    continue
                }

                add("%N", parameterName)
                if (parameterNullable) {
                    add("?")
                }
                controlFlow(".let {") {
                    if (parameterNullable) {
                        beginNullCheck(CodeBlock.of("it"), sqlParameter.sqlIndexes)
                    }
                    val mapping = parameter.entity.classDeclaration.parseMappingData().getMapping(parameter.entity.type)
                    applyMapper(mapping, parameter.entity.type, parameter.entity.classDeclaration, CodeBlock.of("it"), sqlParameter.sqlIndexes, parameterMappers)
                    if (parameterNullable) {
                        endControlFlow()
                    }
                }
            }
        }

        if (batchParam != null) {
            addStatement("val _builtStmt = _stmt.build()")
            addStatement("_batch.addStatement(_builtStmt)")
            add("_stmt = %T(_builtStmt)", ClassName("com.datastax.oss.driver.api.core.cql", "BoundStatementBuilder"))
            endControlFlow()
            addStatement("val _s = _batch.build()")
        } else {
            addStatement("val _s = _stmt.build()")
        }
    }

    private fun CodeBlock.Builder.beginNullCheck(value: CodeBlock, sqlIndexes: List<Int>) {
        beginControlFlow("if (%L == null)", value)
        for (idx in sqlIndexes) {
            addStatement("_stmt.setToNull(%L)", idx)
        }
        nextControlFlow("else")
    }

    private fun CodeBlock.Builder.bindColumn(
        type: KSType,
        mapping: MappingData?,
        element: KSAnnotated,
        nativeValue: CodeBlock,
        mapperValue: CodeBlock,
        sqlIndexes: List<Int>,
        parameterMappers: FieldFactory
    ) {
        val nativeType = CassandraNativeTypes.findNativeType(type.toTypeName())
        if (nativeType != null && mapping == null) {
            for (idx in sqlIndexes) {
                addStatement("%L", nativeType.bind("_stmt", nativeValue, CodeBlock.of("%L", idx)))
            }
        } else {
            applyMapper(mapping, type, element, mapperValue, sqlIndexes, parameterMappers)
        }
    }

    private fun CodeBlock.Builder.applyMapper(
        mapping: MappingData?,
        type: KSType,
        element: KSAnnotated,
        value: CodeBlock,
        sqlIndexes: List<Int>,
        parameterMappers: FieldFactory
    ) {
        val mapper = if (mapping?.mapper != null) {
            parameterMappers.get(mapping.mapper!!, mapping.tag)
        } else {
            parameterMappers.get(CassandraTypes.parameterColumnMapper, type, element)
        }
        for (idx in sqlIndexes) {
            addStatement("%N.apply(_stmt, %L, %L)", mapper, idx, value)
        }
    }
}
