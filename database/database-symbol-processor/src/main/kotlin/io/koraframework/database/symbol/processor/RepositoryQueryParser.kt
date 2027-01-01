package io.koraframework.database.symbol.processor

import com.google.devtools.ksp.symbol.KSFunction
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import io.koraframework.database.processor.common.MethodParameter
import io.koraframework.database.processor.common.QueryParameterException
import io.koraframework.database.processor.common.QueryWithParameters
import io.koraframework.database.symbol.processor.model.QueryParameter
import io.koraframework.ksp.common.exception.ProcessingErrorException
import java.io.BufferedInputStream
import java.nio.charset.Charset

object RepositoryQueryParser {

    fun parse(
        rq: String,
        parameters: List<QueryParameter>,
        method: KSFunctionDeclaration,
        methodType: KSFunction,
        repositoryType: KSType
    ): QueryWithParameters {
        var rawSql = rq
        if (rawSql.startsWith("classpath:/")) {
            val resourcePath = rawSql.replaceFirst("classpath:/", "")
            val file = ClassLoader.getSystemClassLoader().getResource(resourcePath)
                ?: throw ProcessingErrorException(
                    """
                    SQL query resource wasn't found:
                      $rawSql

                    Problem:
                      Query starts with classpath:/ but the resource can't be read from the compilation classpath.

                    Hint:
                      Resource path is resolved relative to classpath roots after the classpath:/ prefix.

                    Fix:
                      Check that the SQL file exists, the path is correct, and the resource is included in the module sources/resources.
                    """.trimIndent(),
                    method
                )
            val content = file.content as BufferedInputStream
            rawSql = content.use {
                it.readAllBytes().toString(Charset.defaultCharset())
            }
        }
        rawSql = rawSql.trim()

        val parser = QueryMacrosParser()
        rawSql = parser.parse(rawSql, method, methodType, repositoryType)
        try {
            return QueryWithParameters.parse(rawSql, parameters.map { toMethodParameter(it) })
        } catch (e: QueryParameterException) {
            val declaration = e.parameterIndex()?.let { parameters[it].variable } ?: method
            throw ProcessingErrorException(e.message!!, declaration)
        }
    }

    private fun toMethodParameter(parameter: QueryParameter): MethodParameter = when (parameter) {
        is QueryParameter.ConnectionParameter -> MethodParameter.Connection()
        is QueryParameter.SimpleParameter -> MethodParameter.Simple(parameter.name)
        is QueryParameter.EntityParameter -> MethodParameter.Entity(parameter.name, parameter.entity.columns.map { it.queryParameterName(parameter.name) })
        is QueryParameter.BatchParameter -> toMethodParameter(parameter.parameter)
    }
}
