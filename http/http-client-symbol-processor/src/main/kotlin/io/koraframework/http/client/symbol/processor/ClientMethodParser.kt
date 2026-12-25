package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeParameter
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientResponseMapper
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.responseCodeMapper
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.responseCodeMappers
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.CommonClassNames.isCompletionStage
import io.koraframework.ksp.common.KspCommonUtils.findRepeatableAnnotation
import io.koraframework.ksp.common.exception.ProcessingErrorException
import io.koraframework.ksp.common.parseMappingData

internal class ClientMethodParser(private val resolver: Resolver) {

    fun parseMethods(declaration: KSClassDeclaration): List<MethodData> {
        val result = ArrayList<MethodData>()
        val methodNames = HashSet<String>()
        declaration.getAllFunctions().forEach { function ->
            if (function.isAbstract) {
                val methodName = function.simpleName.asString()
                if (methodName in RESERVED_METHOD_NAMES) {
                    throw ProcessingErrorException(
                        """
                        HTTP client method name is reserved:
                          ${declaration.simpleName.asString()}.$methodName

                        Problem:
                          Per-method config is generated as an accessor named after the method, and '$methodName' is already a client-level config property.

                        Fix:
                          Rename the method; the route path does not depend on the method name.
                        """.trimIndent(),
                        function
                    )
                }
                if (!methodNames.add(methodName)) {
                    throw ProcessingErrorException(
                        """
                        HTTP client methods can't be overloaded:
                          ${declaration.simpleName.asString()}.$methodName

                        Problem:
                          Method '$methodName' is declared more than once, but generated fields and per-method config are keyed by the method name.

                        Fix:
                          Give each HTTP client method a unique name.
                        """.trimIndent(),
                        function
                    )
                }
                val parameters = mutableListOf<Parameter>()
                for (i in function.parameters.indices) {
                    val parameter = Parameter.parseParameter(function, i)
                    parameters.add(parameter)
                }
                val returnType = function.returnType!!.resolve()
                val responseCodeMappers = this.parseMapperData(function)
                val responseMapper = function.parseMappingData().getMapping(httpClientResponseMapper)
                result.add(MethodData(function, returnType, responseMapper, responseCodeMappers, parameters))
            }
        }
        return result
    }

    private fun parseMapperData(declaration: KSFunctionDeclaration): List<ResponseCodeMapperData> {
        return declaration.findRepeatableAnnotation(responseCodeMapper, responseCodeMappers).map { mapper ->
            val type = mapper.findValueNoDefault<KSType>("type")
            val mapperType = mapper.findValueNoDefault<KSType>("mapper")
            val code = mapper.findValueNoDefault<Int>("code")!!
            if (type == null && mapperType == null) {
                return@map ResponseCodeMapperData(code, null, null, true)
            }
            val isAssignable = when {
                type != null -> declaration.returnType!!.resolve().isAssignableFrom(type)
                mapperType != null -> {
                    val supertype = mapperType.findSupertype(resolver, httpClientResponseMapper)!!
                    var typeArg = supertype.arguments[0].type?.resolve() ?: resolver.builtIns.anyType
                    if (typeArg.isCompletionStage()) {
                        typeArg = typeArg.arguments[0].type?.resolve() ?: resolver.builtIns.anyType
                    }
                    typeArg.declaration is KSTypeParameter
                        || declaration.returnType!!.resolve().isAssignableFrom(typeArg)
                        || typeArg.declaration.qualifiedName?.asString() == Any::class.qualifiedName
                }

                else -> throw IllegalStateException("Kora internal error: response code mapper has neither response type nor mapper type for ${declaration.simpleName.asString()}")
            }

            ResponseCodeMapperData(code, type, mapperType, isAssignable)
        }
    }

    private companion object {
        // accessors that the generated config interface inherits from DeclarativeHttpClientConfig
        private val RESERVED_METHOD_NAMES = setOf("url", "telemetry", "requestTimeout")
    }
}
