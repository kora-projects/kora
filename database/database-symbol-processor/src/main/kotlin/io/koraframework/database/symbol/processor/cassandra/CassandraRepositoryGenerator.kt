package io.koraframework.database.symbol.processor.cassandra

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSFunction
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.database.symbol.processor.AbstractRepositoryGenerator
import io.koraframework.database.symbol.processor.DbUtils.queryMethodBuilder
import io.koraframework.database.symbol.processor.DbUtils.resultMapperName
import io.koraframework.database.symbol.processor.Mapper
import io.koraframework.database.symbol.processor.QueryWithParameters
import io.koraframework.database.symbol.processor.addQueryContext
import io.koraframework.database.symbol.processor.cassandra.StatementSetterGenerator.setPreparedStatementParams
import io.koraframework.database.symbol.processor.model.QueryParameter
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.CommonClassNames.isFlow
import io.koraframework.ksp.common.CommonClassNames.isList
import io.koraframework.ksp.common.FieldFactory
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KotlinPoetUtils.nextControlFlow
import io.koraframework.ksp.common.KotlinPoetUtils.observe
import io.koraframework.ksp.common.parseMappingData


class CassandraRepositoryGenerator(resolver: Resolver) : AbstractRepositoryGenerator(
    resolver, CassandraTypes.repository, CassandraTypes.connection, CassandraTypes.connectionFactory, CassandraTypes.parameterColumnMapper, "_cassandraSession", "_parameter_mapper"
) {
    override fun isNativeType(type: KSType) = CassandraNativeTypes.findNativeType(type.toTypeName()) != null

    override fun generate(
        typeBuilder: TypeSpec.Builder,
        methodNumber: Int,
        method: KSFunctionDeclaration,
        methodType: KSFunction,
        query: QueryWithParameters,
        parameters: List<QueryParameter>,
        resultMapper: String?,
        parameterMappers: FieldFactory
    ): FunSpec {
        val b = method.queryMethodBuilder(resolver)

        val queryContextFieldName = typeBuilder.addQueryContext(query, methodNumber, method)
        b.addStatement("val _query = %L", queryContextFieldName)

        val batchParam = parameters.firstOrNull { it is QueryParameter.BatchParameter }
        val profile = method.findAnnotation(CassandraTypes.cassandraProfileAnnotation)?.findValue<String>("value")
        val returnType = methodType.returnType!!

        b.addStatement("val _observation = this._cassandraSession.telemetry().observe(_query)")
        b.addStatement("val _session = this._cassandraSession.currentSession()")
        b.addStatement("_observation.observeConnection()")
        b.addCode("return ")
        b.observe("_observation", returnType.toTypeName()) {
            addStatement("var _stmt = _session.prepare(_query.sql()).boundStatementBuilder()")
            if (profile != null) {
                addStatement("_stmt.setExecutionProfileName(%S)", profile)
            }
            setPreparedStatementParams(query, parameters, batchParam, parameterMappers)
            addStatement("_observation.observeStatement()")
            controlFlow("try") {
                addStatement("val _rs = _session.execute(_s)")
                if (returnType == resolver.builtIns.unitType) {
                } else {
                    addStatement("val _result = %N.apply(_rs)", resultMapper!!)
                    add("_result")
                    if (!methodType.returnType!!.isMarkedNullable) {
                        add("!!")
                    }
                    add("\n")
                }
                nextControlFlow("catch (_e: Exception)") {
                    addStatement("_observation.observeError(_e)")
                    addStatement("throw _e")
                }
                nextControlFlow("finally") {
                    addStatement("_observation.end()")
                }
            }
        }
        return b.build()
    }

    override fun parseResultMapper(method: KSFunctionDeclaration, parameters: List<QueryParameter>, methodType: KSFunction): Mapper? {
        for (parameter in parameters) {
            if (parameter is QueryParameter.BatchParameter) {
                return null
            }
        }
        val returnType = methodType.returnType!!
        val mapperName = method.resultMapperName()
        val mappings = method.parseMappingData()
        val resultSetMapper = mappings.getMapping(CassandraTypes.resultSetMapper)
        val rowMapper = mappings.getMapping(CassandraTypes.rowMapper)
        if (returnType.isFlow()) {
            val flowParam = returnType.arguments[0]
            val returnTypeName = flowParam.toTypeName().copy(false)
            val mapperType = CassandraTypes.rowMapper.parameterizedBy(returnTypeName)
            if (rowMapper != null) {
                return Mapper(rowMapper, mapperType, mapperName)
            }
            return Mapper(mapperType, mapperName)
        }
        val mapperType = CassandraTypes.resultSetMapper.parameterizedBy(returnType.toTypeName())
        if (resultSetMapper != null) {
            return Mapper(resultSetMapper, mapperType, mapperName)
        }
        if (rowMapper != null) {
            if (returnType.isList()) {
                return Mapper(rowMapper, mapperType, mapperName) {
                    CodeBlock.of("%T.listResultSetMapper(%L)", CassandraTypes.resultSetMapper, it)
                }
            } else {
                return Mapper(rowMapper, mapperType, mapperName) {
                    CodeBlock.of("%T.singleResultSetMapper(%L)", CassandraTypes.resultSetMapper, it)
                }
            }
        }
        if (returnType == resolver.builtIns.unitType) {
            return null
        }
        return Mapper(CassandraTypes.resultSetMapper.parameterizedBy(returnType.toTypeName().copy(false)), mapperName)
    }
}
