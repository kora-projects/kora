package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.ksp.toClassName
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientEncoderUtils
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.uriQueryBuilder
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.CommonClassNames.isCollection
import io.koraframework.ksp.common.CommonClassNames.isMap
import io.koraframework.ksp.common.exception.ProcessingErrorException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.regex.Pattern

internal class RequestUriGenerator(private val converters: ParameterConverters) {

    fun addUri(b: CodeBlock.Builder, methodData: MethodData) {
        val method = methodData.declaration
        val hasPathParameters = methodData.parameters.any { it is Parameter.PathParameter }
        val hasQueryParameters = methodData.parameters.any { it is Parameter.QueryParameter }
        if (hasPathParameters || hasQueryParameters) {
            val httpPath = method.findAnnotation(HttpClientClassNames.httpRoute)!!.findValueNoDefault<String>("path")!!
            val uriWithPlaceholdersString: String
            if (hasPathParameters) {
                b.add("val _uriNoQuery = this.rootUrl\n");
                val parts = parseRouteParts(httpPath, methodData.parameters);
                val uriWithPlaceholdersStringB = StringBuilder();
                for (routePart in parts) {
                    if (routePart.string != null) {
                        uriWithPlaceholdersStringB.append(routePart.string)
                        b.add("  .plus(%S)\n", routePart.string)
                    } else {
                        uriWithPlaceholdersStringB.append("placeholder");
                        if (converters.requiresConverter(routePart.parameter!!.parameter.type.resolve())) {
                            val converterName = converters.converterName(methodData, routePart.parameter.parameter);
                            // Replace "+" with "%20" because URLEncoder.encode, following
                            // application/x-www-form-urlencoded rules, encodes spaces as "+".
                            b.add(
                                "  .plus(%T.encode(this.%L.convert(%N), %T.UTF_8, true))\n",
                                httpClientEncoderUtils,
                                converterName,
                                routePart.parameter.parameter.name?.asString(),
                                StandardCharsets::class.asClassName()
                            );
                        } else {
                            // Replace "+" with "%20" because URLEncoder.encode, following
                            // application/x-www-form-urlencoded rules, encodes spaces as "+".
                            b.add(
                                "  .plus(%T.encode(%N%L, %T.UTF_8, true))\n",
                                httpClientEncoderUtils,
                                routePart.parameter.parameter.name?.asString(),
                                converters.toStringCall(routePart.parameter.parameter.type.resolve()),
                                StandardCharsets::class.asClassName()
                            );
                        }
                    }
                }
                uriWithPlaceholdersString = uriWithPlaceholdersStringB.toString();
                b.add(";\n");
            } else {
                val matcher = PATH_PARAM_PATTERN.matcher(httpPath)
                val pathUnmatched: MutableList<String> = java.util.ArrayList()
                while (matcher.find()) {
                    val group = matcher.group()
                    pathUnmatched.add(group)
                }

                if (pathUnmatched.isNotEmpty()) {
                    throw ProcessingErrorException(httpPathError(httpPath, "Path template contains parameters that have no matching @Path method parameter: $pathUnmatched"), method)
                }

                b.addStatement("val _uriNoQuery = this.rootUrl + %S", httpPath);
                uriWithPlaceholdersString = httpPath;
            }
            if (!hasQueryParameters) {
                b.addStatement("val _uri = %T.create(_uriNoQuery)", URI::class.asClassName())
            } else {
                val uriWithPlaceholders: URI = try {
                    URI.create(uriWithPlaceholdersString);
                } catch (e: Exception) {
                    throw ProcessingErrorException(httpPathError(httpPath, "Path can't be converted to URI: ${e.message}"), method)
                }
                val hasQMark = uriWithPlaceholders.getQuery() != null;
                val hasFirstParam = hasQMark && !uriWithPlaceholders.getQuery().isBlank();
                b.addStatement("val _query = %T(%L, %L)", uriQueryBuilder, !hasQMark, hasFirstParam);

                methodData.parameters.filterIsInstance<Parameter.QueryParameter>().forEach {
                    var parameterType = it.parameter.type.resolve()
                    var literalName = it.parameter.name!!.asString()
                    val iterable = parameterType.isCollection()
                    val nullable = parameterType.isMarkedNullable

                    if (nullable) {
                        b.beginControlFlow("if (%N != null)", literalName)
                    }

                    if (parameterType.isMap()) {
                        val keyType = parameterType.arguments[0].type?.resolve()
                        if (keyType!!.declaration.let { it as KSClassDeclaration }.toClassName() != String::class.asClassName()) {
                            throw ProcessingErrorException(mapKeyError("@Query", keyType.toString()), method)
                        }

                        b.beginControlFlow("%L.forEach { (_k, _v) -> ", literalName)
                            .beginControlFlow("if (!_k.isNullOrBlank())")

                        val argType = parameterType.arguments[1].type?.resolve()!!
                        if (argType.isMarkedNullable) {
                            b.beginControlFlow("if (_v == null)")
                                .addStatement("_query.add(_k)")
                                .nextControlFlow("else")
                        }

                        if (!converters.requiresConverter(argType)) {
                            b.addStatement("_query.add(_k, _v%L)", converters.toStringCall(argType))
                        } else if (argType.isCollection() && argType.arguments[0].type != null) {
                            val resolvedArg = argType.arguments[0].type?.resolve()!!
                            b.beginControlFlow("_v.forEach { _vv -> ")

                            if (resolvedArg.isMarkedNullable) {
                                b.beginControlFlow("if(_vv == null)")
                                    .addStatement("_query.add(_k)")
                                    .nextControlFlow("else")
                            }

                            if (!converters.requiresConverter(resolvedArg)) {
                                b.addStatement("_query.add(_k, _vv%L)", converters.toStringCall(resolvedArg))
                            } else {
                                b.addStatement("_query.add(_k, this.%L.convert(_vv))", converters.converterName(methodData, it.parameter))
                            }

                            if (resolvedArg.isMarkedNullable) {
                                b.endControlFlow()
                            }
                            b.endControlFlow()
                        } else {
                            b.addStatement("_query.add(_k, this.%L.convert(_v))", converters.converterName(methodData, it.parameter))
                        }

                        if (argType.isMarkedNullable) {
                            b.endControlFlow()
                        }
                        b.endControlFlow().endControlFlow()
                    } else {
                        if (iterable) {
                            val argType = parameterType.arguments[0].type?.resolve()
                            val iteratorName = literalName + "_iterator"
                            val paramName = "_" + literalName + "_element"
                            b.addStatement("val %N = %N.iterator()", iteratorName, literalName)
                                .beginControlFlow("if (!%N.hasNext())", iteratorName)
                                .addStatement("_query.unsafeAdd(%S)", URLEncoder.encode(it.queryParameterName, StandardCharsets.UTF_8))
                                .nextControlFlow("else")
                                .add("do {").add(CodeBlock.builder().indent().add("\n").build())
                                .addStatement("val %N = %N.next()", paramName, iteratorName)
                            literalName = paramName

                            if (argType != null) {
                                parameterType = argType
                                if (argType.isMarkedNullable) {
                                    b.add("if (%L == null) _query.unsafeAdd(%S) else ", literalName, URLEncoder.encode(it.queryParameterName, StandardCharsets.UTF_8))
                                }
                            }
                        }

                        if (!converters.requiresConverter(parameterType)) {
                            b.add(
                                "_query.unsafeAdd(%S, %T.encode(%N%L, %T.UTF_8))\n",
                                URLEncoder.encode(it.queryParameterName, StandardCharsets.UTF_8),
                                URLEncoder::class.asClassName(),
                                literalName,
                                converters.toStringCall(parameterType),
                                StandardCharsets::class.asClassName()
                            )
                        } else {
                            b.add(
                                "_query.unsafeAdd(%S, %T.encode(this.%L.convert(%L), %T.UTF_8))\n",
                                URLEncoder.encode(it.queryParameterName, StandardCharsets.UTF_8),
                                URLEncoder::class.asClassName(),
                                converters.converterName(methodData, it.parameter),
                                literalName,
                                StandardCharsets::class.asClassName()
                            )
                        }

                        if (iterable) {
                            b.add(CodeBlock.builder().unindent().build()).add("\n")
                                .add("} while (%N.hasNext())", it.parameter.name!!.asString() + "_iterator")
                            b.endControlFlow()
                        }
                    }

                    if (nullable) {
                        b.endControlFlow()
                    }
                }
                b.addStatement("val _uri = %T.create(_uriNoQuery + _query.build())", URI::class.asClassName());
            }
        } else {
            b.addStatement("val _uri = this.%L", method.simpleName.asString() + "Uri");
        }
    }

    private fun parseRouteParts(httpPath: String, parameters: List<Parameter>): List<RoutePart> {
        var parts = listOf(RoutePart(null, httpPath))
        for (parameter in parameters) {
            val newList = arrayListOf<RoutePart>()
            if (parameter is Parameter.PathParameter) {
                for (part in parts) {
                    if (part.parameter != null) {
                        newList.add(part)
                    } else {
                        var from = 0
                        val token = "{" + parameter.pathParameterName + "}"
                        while (true) {
                            val idx = part.string!!.indexOf(token, from)
                            from = if (idx < 0) {
                                val str = part.string.substring(from)
                                if (str.isNotEmpty()) {
                                    newList.add(RoutePart(null, str))
                                }
                                break
                            } else {
                                val str = part.string.substring(from, idx)
                                if (str.isNotEmpty()) {
                                    newList.add(RoutePart(null, str))
                                }
                                newList.add(RoutePart(parameter, null))
                                idx + token.length
                            }
                        }
                    }
                }
                parts = newList
            }
        }
        return parts
    }

    private class RoutePart(val parameter: Parameter.PathParameter?, val string: String?) {
        init {
            check(!(parameter != null && string != null)) {
                "Kora internal error: HTTP client route part can't contain both path parameter and literal path segment"
            }
        }
    }

    private fun httpPathError(httpPath: String, problem: String): String {
        return """
            HTTP client path is invalid:
              $httpPath

            Problem:
              $problem

            Hint:
              Every '{name}' placeholder in the path must have a matching method parameter annotated with @Path("name"), and the final path must be a valid URI path.

            Fix:
              Add the missing @Path parameter, rename the placeholder or annotation value so they match, or remove the unused placeholder.
        """.trimIndent()
    }

    private companion object {
        private val PATH_PARAM_PATTERN: Pattern = Pattern.compile("\\{.+?}")
    }
}
