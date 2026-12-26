package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isOpen
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.*
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toAnnotationSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.toTypeParameterResolver
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpBody
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClient
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientAnnotation
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientDecoderException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientEncoderException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientEncoderUtils
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientRequest
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientRequestMapper
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientResponseException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientResponseMapper
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientTelemetryFactory
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientUnknownException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpCookie
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpHeaders
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpRoute
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.interceptWithClassName
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.interceptWithContainerClassName
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.responseCodeMapper
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.responseCodeMappers
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.stringParameterConverter
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.uriQueryBuilder
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.CommonAopUtils.extendsKeepAopAll
import io.koraframework.ksp.common.CommonAopUtils.overridingKeepAop
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.CommonClassNames.isCollection
import io.koraframework.ksp.common.CommonClassNames.isCompletionStage
import io.koraframework.ksp.common.CommonClassNames.isMap
import io.koraframework.ksp.common.FunctionUtils.isSuspend
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.findRepeatableAnnotation
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.resolveToUnderlying
import io.koraframework.ksp.common.MappingData
import io.koraframework.ksp.common.TagUtils.addTag
import io.koraframework.ksp.common.TagUtils.toTagAnnotation
import io.koraframework.ksp.common.exception.ProcessingErrorException
import io.koraframework.ksp.common.parseMappingData
import java.io.Closeable
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.regex.Pattern

private const val MAX_CONSTRUCTOR_PARAMETERS = 254 // The JVM also counts the receiver.
private const val DEPENDENCIES_PER_HOLDER = 250

class ClientClassGenerator(private val resolver: Resolver) {

    private val PATH_PARAM_PATTERN: Pattern = Pattern.compile("\\{.+?}")
    private val closeable = resolver.getClassDeclarationByName(Closeable::class.qualifiedName!!)!!.asStarProjectedType()

    fun generate(declaration: KSClassDeclaration): TypeSpec {
        val typeName = declaration.clientName()
        val methods = this.parseMethods(declaration)
        val builder = declaration.extendsKeepAopAll(typeName, resolver)
            .generated(ClientClassGenerator::class)

        declaration.findAnnotation(CommonClassNames.root)
            ?.let { builder.addAnnotation(it.toAnnotationSpec()) }

        declaration.findAnnotation(CommonClassNames.component)
            ?.let { builder.addAnnotation(it.toAnnotationSpec()) }

        builder.primaryConstructor(this.buildConstructor(builder, declaration, methods))
        builder.addProperty("rootUrl", String::class.asClassName(), KModifier.PRIVATE, KModifier.FINAL);

        for (method in methods) {
            if (method.declaration.isSuspend()) {
                throw ProcessingErrorException(
                    """
                    HTTP client method is invalid:
                      ${method.declaration.simpleName.asString()}

                    Problem:
                      Suspend methods are not supported by the HTTP client generator.

                    Hint:
                      Generated HTTP clients currently support regular blocking signatures and supported async wrapper return types, not Kotlin suspend functions.
                      For structured concurrency, enable Java preview features with --enable-preview and use StructuredTaskScope, for example:

                        fun getDashboard(userId: Long): Dashboard =
                            StructuredTaskScope.open(
                                StructuredTaskScope.Joiner.awaitAllSuccessfulOrThrow<Any>(),
                            ).use { scope ->
                                val profile = scope.fork(Callable { profileHttpClient.getProfile(userId) })
                                val recommendations = scope.fork(Callable { recommendationsHttpClient.getForUser(userId) })

                                scope.join()

                                Dashboard(profile.get(), recommendations.get())
                            }

                    Fix:
                      Remove suspend from the method or expose an async return type supported by Kora HTTP client.
                    """.trimIndent(),
                    method.declaration
                )
            }

            builder.addProperty(method.declaration.simpleName.asString() + "Client", httpClient, KModifier.PRIVATE, KModifier.FINAL)
            builder.addProperty(method.declaration.simpleName.asString() + "RequestTimeout", Duration::class.asClassName().copy(true), KModifier.PRIVATE, KModifier.FINAL)
            builder.addProperty(method.declaration.simpleName.asString() + "UriTemplate", String::class, KModifier.PRIVATE, KModifier.FINAL);
            val hasUriParameters = method.parameters.any { it is Parameter.QueryParameter || it is Parameter.PathParameter }
            if (!hasUriParameters) {
                builder.addProperty(method.declaration.simpleName.asString() + "Uri", URI::class.asClassName(), KModifier.PRIVATE, KModifier.FINAL);
            }
            val funSpec = this.buildFunction(method)
            builder.addFunction(funSpec)
        }
        return builder.build()
    }

    private fun parseParametersConverters(methods: List<MethodData>): Map<String, ParameterizedTypeName> {
        val result = hashMapOf<String, ParameterizedTypeName>()
        for (method in methods) {
            for (parameter in method.parameters) {
                when (parameter) {
                    is Parameter.PathParameter -> {
                        val parameterType = parameter.parameter.type.resolve()
                        if (requiresConverter(parameterType)) {
                            result.put(getConverterName(method, parameter.parameter), getConverterTypeName(parameterType))
                        }
                    }

                    is Parameter.QueryParameter -> {
                        var parameterType = parameter.parameter.type.resolve()
                        if (parameterType.isMap()) {
                            parameterType = parameterType.arguments[1].type?.resolve() ?: continue
                        }
                        if (parameterType.isCollection()) {
                            parameterType = parameterType.arguments[0].type?.resolve() ?: continue
                        }

                        if (requiresConverter(parameterType)) {
                            result.put(getConverterName(method, parameter.parameter), getConverterTypeName(parameterType))
                        }
                    }

                    is Parameter.HeaderParameter -> {
                        var parameterType = parameter.parameter.type.resolveUnaliased()
                        if (parameterType.isCollection()) {
                            parameterType = parameterType.arguments[0].type?.resolveUnaliased() ?: continue
                        } else if (parameterType.isMap()) {
                            parameterType = parameterType.arguments[1].type?.resolveUnaliased() ?: continue
                        }

                        if (requiresConverter(parameterType) && !parameterType.isClass(httpHeaders)) {
                            result.put(getConverterName(method, parameter.parameter), getConverterTypeName(parameterType))
                        }
                    }

                    is Parameter.CookieParameter -> {
                        var parameterType = parameter.parameter.type.resolveUnaliased()
                        if (parameterType.isCollection()) {
                            parameterType = parameterType.arguments[0].type?.resolveUnaliased() ?: continue
                        } else if (parameterType.isMap()) {
                            parameterType = parameterType.arguments[1].type?.resolveUnaliased() ?: continue
                        }

                        if (requiresConverter(parameterType) && !parameterType.isClass(httpCookie)) {
                            result.put(getConverterName(method, parameter.parameter), getConverterTypeName(parameterType))
                        }
                    }
                }
            }
        }
        return result
    }

    private fun requiresConverter(type: KSType): Boolean {
        val notNullType = type.makeNotNullable()
        return notNullType != resolver.builtIns.stringType &&
            notNullType != resolver.builtIns.numberType &&
            notNullType != resolver.builtIns.byteType &&
            notNullType != resolver.builtIns.shortType &&
            notNullType != resolver.builtIns.intType &&
            notNullType != resolver.builtIns.longType &&
            notNullType != resolver.builtIns.floatType &&
            notNullType != resolver.builtIns.doubleType &&
            notNullType != resolver.builtIns.charType &&
            notNullType != resolver.builtIns.booleanType
    }

    // typealiases are expanded so that alias-typed parameters are handled like their underlying types
    private fun KSTypeReference.resolveUnaliased(): KSType {
        val underlying = resolveToUnderlying()
        return if (resolve().isMarkedNullable) underlying.makeNullable() else underlying
    }

    private fun KSType.isClass(className: ClassName) = declaration.qualifiedName?.asString() == className.canonicalName

    private fun toStringCall(type: KSType): String {
        return if (type.makeNotNullable() == resolver.builtIns.stringType) "" else ".toString()"
    }

    // "!!" on a mapper whose apply() is declared non-null in Kotlin produces an "unnecessary non-null assertion" warning
    private fun notNullAssertion(mapper: KSType?): String {
        val apply = (mapper?.declaration as? KSClassDeclaration)?.getAllFunctions()
            ?.firstOrNull { it.simpleName.asString() == "apply" && it.parameters.size == 1 }
        val returnType = apply?.returnType?.resolve() ?: return "!!"
        return if (returnType.declaration !is KSTypeParameter && returnType.nullability == Nullability.NOT_NULL) "" else "!!"
    }

    private fun getConverterName(methodData: MethodData, parameter: KSValueParameter): String {
        val parameterIndex = methodData.declaration.parameters.indexOfFirst { it.name?.asString() == parameter.name?.asString() }
        return methodData.declaration.simpleName.asString() + "_" + parameterIndex + "Converter"
    }

    private fun getConverterTypeName(type: KSType): ParameterizedTypeName {
        return stringParameterConverter.parameterizedBy(type.makeNotNullable().toTypeName())
    }

    private fun buildFunction(methodData: MethodData): FunSpec {
        val method = methodData.declaration
        val m = method.overridingKeepAop(resolver)
        val b = CodeBlock.builder()

        val httpRoute = method.findAnnotation(HttpClientClassNames.httpRoute)!!
        val httpMethod = httpRoute.findValueNoDefault<String>("method")!!
        b.addStatement("val _client = this.%L", method.simpleName.asString() + "Client");
        b.addStatement("val _headers = %T.of()", httpHeaders);
        b.addStatement("val _uriTemplate = this.%L", method.simpleName.asString() + "UriTemplate");
        b.addStatement("val _requestTimeout = this.%L", method.simpleName.asString() + "RequestTimeout");

        val hasPathParameters = methodData.parameters.any { it is Parameter.PathParameter }
        val hasQueryParameters = methodData.parameters.any { it is Parameter.QueryParameter }
        val bodyParameter = methodData.parameters.filterIsInstance<Parameter.BodyParameter>().firstOrNull()

        if (hasPathParameters || hasQueryParameters) {
            val httpPath = httpRoute.findValueNoDefault<String>("path")!!
            val uriWithPlaceholdersString: String
            if (hasPathParameters) {
                b.add("val _uriNoQuery = this.rootUrl\n");
                val parts = this.parseRouteParts(httpPath, methodData.parameters);
                val uriWithPlaceholdersStringB = StringBuilder();
                for (routePart in parts) {
                    if (routePart.string != null) {
                        uriWithPlaceholdersStringB.append(routePart.string)
                        b.add("  .plus(%S)\n", routePart.string)
                    } else {
                        uriWithPlaceholdersStringB.append("placeholder");
                        if (requiresConverter(routePart.parameter!!.parameter.type.resolve())) {
                            val converterName = getConverterName(methodData, routePart.parameter.parameter);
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
                                toStringCall(routePart.parameter.parameter.type.resolve()),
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

                        if (!requiresConverter(argType)) {
                            b.addStatement("_query.add(_k, _v%L)", toStringCall(argType))
                        } else if (argType.isCollection() && argType.arguments[0].type != null) {
                            val resolvedArg = argType.arguments[0].type?.resolve()!!
                            b.beginControlFlow("_v.forEach { _vv -> ")

                            if (resolvedArg.isMarkedNullable) {
                                b.beginControlFlow("if(_vv == null)")
                                    .addStatement("_query.add(_k)")
                                    .nextControlFlow("else")
                            }

                            if (!requiresConverter(resolvedArg)) {
                                b.addStatement("_query.add(_k, _vv%L)", toStringCall(resolvedArg))
                            } else {
                                b.addStatement("_query.add(_k, this.%L.convert(_vv))", getConverterName(methodData, it.parameter))
                            }

                            if (resolvedArg.isMarkedNullable) {
                                b.endControlFlow()
                            }
                            b.endControlFlow()
                        } else {
                            b.addStatement("_query.add(_k, this.%L.convert(_v))", getConverterName(methodData, it.parameter))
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

                        if (!requiresConverter(parameterType)) {
                            b.add(
                                "_query.unsafeAdd(%S, %T.encode(%N%L, %T.UTF_8))\n",
                                URLEncoder.encode(it.queryParameterName, StandardCharsets.UTF_8),
                                URLEncoder::class.asClassName(),
                                literalName,
                                toStringCall(parameterType),
                                StandardCharsets::class.asClassName()
                            )
                        } else {
                            b.add(
                                "_query.unsafeAdd(%S, %T.encode(this.%L.convert(%L), %T.UTF_8))\n",
                                URLEncoder.encode(it.queryParameterName, StandardCharsets.UTF_8),
                                URLEncoder::class.asClassName(),
                                getConverterName(methodData, it.parameter),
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
        b.add("\n\n")
        methodData.parameters.filterIsInstance<Parameter.HeaderParameter>().forEach {
            var parameterType = it.parameter.type.resolveUnaliased()
            var literalName = it.parameter.name!!.asString()
            val iterable = parameterType.isCollection()
            val nullable = parameterType.isMarkedNullable
            if (nullable) {
                b.beginControlFlow("if (%N != null)", it.parameter.name?.asString().toString())
            }

            if (parameterType.isClass(httpHeaders)) {
                b.beginControlFlow("%L.forEach { _e -> ", literalName)
                b.addStatement("_headers.add(_e.key, _e.value)", getConverterName(methodData, it.parameter))
                b.endControlFlow()
            } else if (parameterType.isMap()) {
                val keyType = parameterType.arguments[0].type?.resolveUnaliased()
                if (!keyType!!.isClass(String::class.asClassName())) {
                    throw ProcessingErrorException(mapKeyError("@Header", keyType.toString()), method)
                }

                b.beginControlFlow("%L.forEach { _k, _v -> ", literalName)
                    .beginControlFlow("if(!_k.isNullOrBlank())")

                val argType = parameterType.arguments[1].type?.resolveUnaliased()!!
                if (argType.isMarkedNullable) {
                    b.beginControlFlow("if(_v != null)")
                }

                if (!requiresConverter(argType)) {
                    b.addStatement("_headers.add(_k, _v%L)", toStringCall(argType))
                } else {
                    b.addStatement("_headers.add(_k, this.%L.convert(_v))", getConverterName(methodData, it.parameter))
                }

                if (argType.isMarkedNullable) {
                    b.endControlFlow()
                }
                b.endControlFlow().endControlFlow()
            } else {
                if (iterable) {
                    val argType = parameterType.arguments[0].type?.resolveUnaliased()
                    val iteratorName = literalName + "_iterator"
                    val paramName = "_" + literalName + "_element"
                    b.addStatement("val %N = %N.iterator()", iteratorName, literalName)
                        .beginControlFlow("while (%N.hasNext())", it.parameter.name!!.asString() + "_iterator")
                        .addStatement("val %N = %N.next()", paramName, iteratorName)
                    literalName = paramName

                    if (argType != null) {
                        parameterType = argType
                        if (argType.isMarkedNullable) {
                            b.add("if (%L != null) ", literalName)
                        }
                    }
                }

                if (!requiresConverter(parameterType)) {
                    b.addStatement("_headers.add(%S, %N%L)", it.headerName, literalName, toStringCall(parameterType))
                } else {
                    b.addStatement("_headers.add(%S, this.%N.convert(%N))", it.headerName, getConverterName(methodData, it.parameter), literalName)
                }

                if (iterable) {
                    b.endControlFlow().add("\n")
                }
            }

            if (nullable) {
                b.endControlFlow()
            }
        }
        methodData.parameters.filterIsInstance<Parameter.CookieParameter>().forEach {
            var parameterType = it.parameter.type.resolveUnaliased()
            var literalName = it.parameter.name!!.asString()
            val iterable = parameterType.isCollection()
            val nullable = parameterType.isMarkedNullable
            if (nullable) {
                b.beginControlFlow("if (%N != null)", it.parameter.name?.asString().toString())
            }

            if (parameterType.isClass(httpCookie)) {
                b.addStatement("_headers.add(\"Cookie\", %L.toValue())", literalName)
            } else if (parameterType.isMap()) {
                val keyType = parameterType.arguments[0].type?.resolveUnaliased()
                if (!keyType!!.isClass(String::class.asClassName())) {
                    throw ProcessingErrorException(mapKeyError("@Cookie", keyType.toString()), method)
                }

                b.beginControlFlow("%L.forEach { _k, _v -> ", literalName)
                    .beginControlFlow("if(!_k.isNullOrBlank())")

                val argType = parameterType.arguments[1].type?.resolveUnaliased()!!
                if (argType.isMarkedNullable) {
                    b.beginControlFlow("if(_v != null)")
                }

                if (!requiresConverter(argType)) {
                    b.addStatement("_headers.add(\"Cookie\", _k + \"=\" + _v%L)", toStringCall(argType))
                } else {
                    b.addStatement("_headers.add(\"Cookie\", _k + \"=\" + this.%L.convert(_v))", getConverterName(methodData, it.parameter))
                }

                if (argType.isMarkedNullable) {
                    b.endControlFlow()
                }
                b.endControlFlow().endControlFlow()
            } else {
                if (iterable) {
                    val argType = parameterType.arguments[0].type?.resolveUnaliased()
                    val iteratorName = literalName + "_iterator"
                    val paramName = "_" + literalName + "_element"
                    b.addStatement("val %N = %N.iterator()", iteratorName, literalName)
                        .beginControlFlow("while (%N.hasNext())", it.parameter.name!!.asString() + "_iterator")
                        .addStatement("val %N = %N.next()", paramName, iteratorName)
                    literalName = paramName

                    if (argType != null) {
                        parameterType = argType
                        if (argType.isMarkedNullable) {
                            b.add("if (%L != null) ", literalName)
                        }
                    }
                }

                if (!requiresConverter(parameterType)) {
                    b.addStatement("_headers.add(\"Cookie\", \"%L=\" + %N%L)", it.name, literalName, toStringCall(parameterType))
                } else {
                    b.addStatement("_headers.add(\"Cookie\", \"%L=\" + this.%N.convert(%N))", it.name, getConverterName(methodData, it.parameter), literalName)
                }

                if (iterable) {
                    b.endControlFlow().add("\n")
                }
            }

            if (nullable) {
                b.endControlFlow()
            }
        }
        b.add("\n")
        if (bodyParameter == null) {
            b.addStatement("val _body = %T.empty()", httpBody)
        } else {
            val requestMapperName = method.simpleName.asString() + "RequestMapper";
            b.add("val _body = ").controlFlow("try") {
                addStatement("this.%N.apply(%N)", requestMapperName, bodyParameter.parameter.name?.asString())
                nextControlFlow("catch (_e: %T)", httpClientException)
                addStatement("throw _e")
                nextControlFlow("catch (_e: Exception)")
                addStatement("throw %T(_e)", httpClientEncoderException)
            }
        }

        b.addStatement("val _request = %T.of(%S, _uri, _uriTemplate, _headers, _body, _requestTimeout)", httpClientRequest, httpMethod);

        val resolvedReturnType = method.returnType!!.resolveToUnderlying()
        val streaming = resolvedReturnType.isStreamingResponse()
        val returnStatement = if (streaming) "return@run " else "return "
        b.add("try {").indent().add("\n")
        if (streaming) {
            b.addStatement("val _response = _client.execute(_request)")
            b.addStatement("val _result: %T", methodData.returnType.toTypeName())
            b.addStatement("val _hasBody: Boolean")
            b.beginControlFlow("try")
            b.add("_result = %M {", MemberName("kotlin", "run")).indent().add("\n")
        } else {
            b.add("_client.execute(_request).%M { _response ->", MemberName("kotlin.io", "use")).indent().add("\n")
        }
        val isNullableResult = resolvedReturnType.isMarkedNullable
        if (methodData.responseMapper?.mapper != null) {
            val responseMapperName = method.simpleName.asString() + "ResponseMapper"
            b.add(returnStatement)
            b.decodeTry("%N.apply(_response)%L", responseMapperName, if (isNullableResult) "" else notNullAssertion(methodData.responseMapper.mapper))
        } else if (methodData.codeMappers.isEmpty()) {
            b.addStatement("val _code = _response.code()")
            val mapWithoutStatusCheck = methodData.returnType.isEitherResponse()
            if (!mapWithoutStatusCheck) {
                b.beginControlFlow("if (_code in 200..299)")
            }
            if (methodData.returnType.declaration.qualifiedName?.asString() == "kotlin.Unit") {
                b.add("return\n")
            } else {
                val responseMapperName = method.simpleName.asString() + "ResponseMapper"
                b.add(returnStatement)
                b.decodeTry(if (isNullableResult) "%N.apply(_response)" else "%N.apply(_response)!!", responseMapperName)
            }
            if (!mapWithoutStatusCheck) {
                b.nextControlFlow("else")
                b.add("throw %T.fromResponse(_response)", httpClientResponseException)
                b.endControlFlow()
            }
        } else {
            b.add("val _code = _response.code()\n")
            b.controlFlow(returnStatement + "when (_code)") {
                var defaultMapper: ResponseCodeMapperData? = null
                methodData.codeMappers.forEach { codeMapper ->
                    if (codeMapper.code == -1) {
                        defaultMapper = codeMapper
                    } else {
                        val responseMapperName = method.simpleName.asString() + codeMapper.code.toString() + "ResponseMapper"
                        if (codeMapper.assignable) {
                            add("%L -> ", codeMapper.code)
                            decodeTry("%L.apply(_response)%L", responseMapperName, if (isNullableResult) "" else notNullAssertion(codeMapper.mapper))
                        } else {
                            add("%L -> throw %L.apply(_response)%L", codeMapper.code, responseMapperName, notNullAssertion(codeMapper.mapper))
                            b.add("\n")
                        }
                    }
                }
                if (defaultMapper == null) {
                    add("else -> throw %T.fromResponse(_response)", httpClientResponseException)
                } else {
                    val responseMapperName = method.simpleName.asString() + "DefaultResponseMapper"
                    if (defaultMapper.assignable) {
                        add("else -> ")
                        decodeTry("%L.apply(_response)%L", responseMapperName, if (isNullableResult) "" else notNullAssertion(defaultMapper.mapper))
                    } else {
                        add("else -> throw %L.apply(_response)%L", responseMapperName, notNullAssertion(defaultMapper.mapper))
                        b.add("\n")
                    }
                }
            }
        }

        b.unindent()
        b.add("\n}")
        if (streaming) {
            b.add("\n")
            b.addStatement("var _value: Any? = _result")
            b.beginControlFlow("while (true)")
            b.beginControlFlow("_value = when (_value)")
            b.addStatement("is %T<*, *> -> _value.left()", ClassName("io.koraframework.common", "Either"))
            b.addStatement("is %T<*> -> _value.body()", ClassName("io.koraframework.http.common", "HttpResponseEntity"))
            b.addStatement("else -> break")
            b.endControlFlow()
            b.endControlFlow()
            b.addStatement("_hasBody = _value != null")
            b.nextControlFlow("catch (_failure: Throwable)")
            b.beginControlFlow("try")
            b.addStatement("_response.close()")
            b.nextControlFlow("catch (_closeFailure: Throwable)")
            b.beginControlFlow("if (_failure !== _closeFailure)")
            b.addStatement("_failure.addSuppressed(_closeFailure)")
            b.endControlFlow()
            b.endControlFlow()
            b.addStatement("throw _failure")
            b.endControlFlow()
            b.beginControlFlow("if (!_hasBody)")
            b.addStatement("_response.close()")
            b.endControlFlow()
            b.addStatement("return _result")
        }
        b.unindent()
        b.add("\n} catch (_e: %T) {\n", ExecutionException::class.asClassName())
        b.add("  _e.cause?.let {\n")
        b.add("    if (it is %T) throw it\n", RuntimeException::class.asClassName())
        b.add("    throw %T(it)\n", httpClientUnknownException)
        b.add("  }\n")
        b.add("  throw %T(_e)\n", httpClientUnknownException)
        b.add("} catch (_e: %T) {\n", RuntimeException::class.asClassName())
        b.add("  throw _e\n")
        b.add("} catch (_e: Exception) {\n")
        b.add("  throw %T(_e)\n", httpClientUnknownException)
        b.add("}\n")
        return m.addCode(b.build()).build()
    }

    private fun KSType.isStreamingResponse(): Boolean =
        when (declaration.qualifiedName?.asString()) {
            "io.koraframework.http.common.HttpResponseEntity", "io.koraframework.common.Either" ->
                arguments.firstOrNull()?.type?.resolveToUnderlying()?.isStreamingResponse() == true
            else -> closeable.isAssignableFrom(makeNotNullable())
        }

    private fun CodeBlock.Builder.decodeTry(applyStatement: String, vararg args: Any) {
        controlFlow("try") {
            addStatement(applyStatement, *args)
            nextControlFlow("catch (_e: %T)", httpClientException)
            addStatement("throw _e")
            nextControlFlow("catch (_e: Exception)")
            addStatement("throw %T(_e)", httpClientDecoderException)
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

    private fun mapKeyError(annotation: String, keyType: String): String {
        return """
            $annotation map parameter has unsupported key type:
              $keyType

            Problem:
              HTTP query, header, and cookie maps use map keys as HTTP names, so keys must be String.

            Hint:
              The map value type may be converted, but the key is used directly as the query/header/cookie name.

            Fix:
              Change the parameter type to Map<String, T>, or use separate annotated parameters for non-string keys.
        """.trimIndent()
    }


    private fun buildConstructor(tb: TypeSpec.Builder, declaration: KSClassDeclaration, methods: List<MethodData>): FunSpec {
        val parameterConverters = parseParametersConverters(methods)
        val packageName = declaration.packageName.asString()
        val configClassName = declaration.configName()
        val annotation = declaration.findAnnotation(httpClientAnnotation)!!
        var configPath = declaration.findAnnotation(ClassName("io.koraframework.http.client.common.annotation", "HttpClient"))
            ?.findValue<String>("value")!!
        if (configPath.isBlank()) {
            val lowercaseName = StringBuilder(declaration.simpleName.asString())
            lowercaseName.setCharAt(0, lowercaseName[0].lowercaseChar())
            configPath = "httpClient.$lowercaseName"
        }
        val telemetryTag = annotation.findValueNoDefault<KSType>("telemetryTag")
        val httpClientTag = annotation.findValueNoDefault<KSType>("httpClientTag")
        val clientParameter = ParameterSpec.builder("httpClient", httpClient)
            .addTag(httpClientTag?.declaration?.let { it as KSClassDeclaration }?.toClassName())
        val telemetryParameter = ParameterSpec.builder("telemetryFactory", httpClientTelemetryFactory)
            .addTag(telemetryTag?.declaration?.let { it as KSClassDeclaration }?.toClassName())
        val classInterceptors = declaration.findRepeatableAnnotation(interceptWithClassName, interceptWithContainerClassName)
            .map { parseInterceptor(it) }
        var interceptorsCount = 0
        val addedInterceptorsMap = HashMap<Interceptor, String>()
        val builder = FunSpec.constructorBuilder()
            .addParameter(clientParameter.build())
            .addParameter("config", ClassName(packageName, configClassName))
            .addParameter(telemetryParameter.build())
        val dependencyProperties = LinkedHashMap<String, ParameterSpec>()
        parameterConverters.forEach { (converterName, converterType) ->
            dependencyProperties[converterName] = ParameterSpec.builder(converterName, converterType).build()
            builder.addParameter(converterName, converterType)
        }
        builder.addStatement("this.rootUrl = config.url()")

        for (classInterceptor in classInterceptors) {
            if (addedInterceptorsMap.containsKey(classInterceptor)) {
                continue
            }
            val name = "_interceptor${interceptorsCount + 1}"
            val p = ParameterSpec.builder(name, classInterceptor.type)
            if (classInterceptor.tag != null) {
                p.addAnnotation(classInterceptor.tag)
            }
            val parameter = p.build()
            builder.addParameter(parameter)
            addedInterceptorsMap[classInterceptor] = name
            interceptorsCount++
        }
        val mapperParameters = HashMap<Pair<TypeName, List<AnnotationSpec>>, ParameterSpec>()
        methods.forEach { methodData: MethodData ->
            val method = methodData.declaration
            val methodInterceptors = methodData.declaration.findRepeatableAnnotation(interceptWithClassName, interceptWithContainerClassName)
                .map { parseInterceptor(it) }
                .filter { !classInterceptors.contains(it) }
                .toCollection(LinkedHashSet())
                .toList()

            methodData.parameters.asSequence().filterIsInstance<Parameter.BodyParameter>().forEach { parameter ->
                val typeParameterResolver = parameter.parameter.type.resolve().declaration.typeParameters.toTypeParameterResolver()
                val requestMapperType = parameter.mapper?.mapper?.toTypeName(typeParameterResolver)
                    ?: httpClientRequestMapper.parameterizedBy(parameter.parameter.type.toTypeName(typeParameterResolver))

                val paramName = method.simpleName.asString() + "RequestMapper"
                val tags = parameter.mapper?.toTagAnnotation()
                val constructorParameter = ParameterSpec.builder(paramName, requestMapperType)
                if (tags != null) {
                    constructorParameter.addAnnotation(tags)
                }
                addMapperParameter(dependencyProperties, builder, mapperParameters, constructorParameter.build())
            }
            if (methodData.responseMapper?.mapper != null) {
                val responseMapperName = method.simpleName.asString() + "ResponseMapper"
                val responseMapperTypeName = methodData.responseMapper.mapper!!.toTypeName()
                addResponseMapper(responseMapperName, methodData.responseMapper.mapper, responseMapperTypeName, methodData, tb, builder, mapperParameters, dependencyProperties)
            } else if (methodData.codeMappers.isEmpty()) {
                if (methodData.returnType.declaration.qualifiedName?.asString() != "kotlin.Unit") {
                    val responseMapperName = method.simpleName.asString() + "ResponseMapper"
                    val responseMapperTypeName = methodData.responseMapperType()
                    addResponseMapper(responseMapperName, methodData.responseMapper?.mapper, responseMapperTypeName, methodData, tb, builder, mapperParameters, dependencyProperties)
                }
            } else {
                for (codeMapper in methodData.codeMappers) {
                    val responseMapperName = method.simpleName.asString() + (if (codeMapper.code > 0) codeMapper.code else "Default").toString() + "ResponseMapper"
                    val responseMapperType = codeMapper.responseMapperType(method.returnType!!.resolve())
                    addResponseMapper(responseMapperName, codeMapper.mapper, responseMapperType, methodData, tb, builder, mapperParameters, dependencyProperties)
                }
            }
            val name = method.simpleName.asString()
            val operationConfigName = name + "OperationConfig"
            builder.addCode(
                "val %L = config.apply(httpClient, %S, %T::class.java, %S, config.%L(), telemetryFactory, %S)\n",
                operationConfigName,
                configPath,
                declaration.toClassName(),
                name,
                name,
                method.findAnnotation(httpRoute)!!.findValueNoDefault<String>("path")!!
            )
            builder.addStatement("this.%LUriTemplate = %L.url()", name, operationConfigName)
            val hasUriParameters = methodData.parameters.any { it is Parameter.QueryParameter || it is Parameter.PathParameter }
            if (!hasUriParameters) {
                builder.addCode("this.%LUri = %T.create(%L.url());\n", name, URI::class.asClassName(), operationConfigName)
            }
            builder.addCode("this.%LRequestTimeout = %L.requestTimeout\n", name, operationConfigName)
            builder.addCode("this.%LClient = %L.client\n", name, operationConfigName)
            if (methodInterceptors.isNotEmpty() || classInterceptors.isNotEmpty()) {
                builder.addCode("\n")
                for (methodInterceptor in methodInterceptors) {
                    if (addedInterceptorsMap.containsKey(methodInterceptor)) {
                        continue
                    }
                    val interceptorName = "_interceptor" + (interceptorsCount + 1)
                    val p = ParameterSpec.builder(interceptorName, methodInterceptor.type)
                    if (methodInterceptor.tag != null) {
                        p.addAnnotation(methodInterceptor.tag)
                    }
                    val parameter = p.build()
                    builder.addParameter(parameter)
                    addedInterceptorsMap[methodInterceptor] = interceptorName
                    interceptorsCount++
                }
                for (methodInterceptor in methodInterceptors.reversed()) {
                    builder.addCode("  .with(%L)", addedInterceptorsMap[methodInterceptor])
                }
                for (methodInterceptor in classInterceptors.reversed()) {
                    builder.addCode("  .with(%L)", addedInterceptorsMap[methodInterceptor])
                }
                builder.addCode("\n")
            }
        }
        val constructor = builder.build()
        val holderNames = HashMap<String, String>()
        val groupedConstructor = if (constructor.parameters.size > MAX_CONSTRUCTOR_PARAMETERS) {
            val grouped = FunSpec.constructorBuilder().addParameters(constructor.parameters.take(3))
            val propertyParameters = dependencyProperties.values.mapTo(HashSet()) { it.name }
            constructor.parameters.drop(3).chunked(DEPENDENCIES_PER_HOLDER).forEachIndexed { index, parameters ->
                val holderName = "$DEPENDENCIES_HOLDER_PREFIX$index"
                val holderParameter = "dependencies$index"
                val holder = TypeSpec.classBuilder(holderName)
                    .primaryConstructor(FunSpec.constructorBuilder().addParameters(parameters).build())
                for (parameter in parameters) {
                    holderNames[parameter.name] = holderParameter
                    holder.addProperty(PropertySpec.builder(parameter.name, parameter.type, KModifier.INTERNAL)
                        .initializer("%N", parameter)
                        .build())
                    if (parameter.name !in propertyParameters) {
                        grouped.addStatement("val %N = %N.%N", parameter, holderParameter, parameter)
                    }
                }
                tb.addType(holder.build())
                grouped.addParameter(holderParameter, ClassName(packageName, declaration.clientName(), holderName))
            }
            grouped.addCode(constructor.body).build()
        } else {
            constructor
        }
        for ((name, parameter) in dependencyProperties) {
            val holder = holderNames[parameter.name]
            val initializer = if (holder == null) CodeBlock.of("%N", parameter) else CodeBlock.of("%N.%N", holder, parameter)
            tb.addProperty(PropertySpec.builder(name, parameter.type, KModifier.PRIVATE).initializer(initializer).build())
        }
        return groupedConstructor
    }

    private fun addResponseMapper(
        mapperName: String,
        mapperType: KSType?,
        mapperTypeName: TypeName,
        methodData: MethodData,
        tb: TypeSpec.Builder,
        builder: FunSpec.Builder,
        mapperParameters: MutableMap<Pair<TypeName, List<AnnotationSpec>>, ParameterSpec>,
        dependencyProperties: MutableMap<String, ParameterSpec>
    ) {
        val declaration = mapperType?.declaration
        if (declaration is KSClassDeclaration && declaration.classKind == ClassKind.OBJECT) {
            tb.addProperty(PropertySpec.builder(mapperName, mapperTypeName, KModifier.PRIVATE).initializer("%T", declaration.toClassName()).build())
            return
        }
        if (declaration is KSClassDeclaration && !declaration.isOpen() && declaration.getConstructors().count() == 1 && declaration.getConstructors().first().parameters.isEmpty()) {
            tb.addProperty(PropertySpec.builder(mapperName, mapperTypeName, KModifier.PRIVATE).initializer("%T()", declaration.toClassName()).build())
            return
        }
        val mapperParameter = ParameterSpec.builder(mapperName, mapperTypeName)
        val responseMapperTags = methodData.responseMapper?.toTagAnnotation()
        if (responseMapperTags != null) {
            mapperParameter.addAnnotation(responseMapperTags)
        }
        addMapperParameter(dependencyProperties, builder, mapperParameters, mapperParameter.build())
    }

    private fun addMapperParameter(
        dependencyProperties: MutableMap<String, ParameterSpec>,
        constructor: FunSpec.Builder,
        parameters: MutableMap<Pair<TypeName, List<AnnotationSpec>>, ParameterSpec>,
        mapper: ParameterSpec
    ) {
        val existing = parameters.putIfAbsent(mapper.type to mapper.annotations, mapper)
        if (existing == null) {
            constructor.addParameter(mapper)
        }
        dependencyProperties[mapper.name] = existing ?: mapper
    }

    private fun parseMethods(declaration: KSClassDeclaration): List<MethodData> {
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

    companion object {
        // accessors that the generated config interface inherits from DeclarativeHttpClientConfig
        private val RESERVED_METHOD_NAMES = setOf("url", "telemetry", "requestTimeout")
    }

    data class MethodData(
        val declaration: KSFunctionDeclaration,
        val returnType: KSType,
        val responseMapper: MappingData?,
        val codeMappers: List<ResponseCodeMapperData>,
        val parameters: List<Parameter>
    ) {
        fun responseMapperType() = httpClientResponseMapper.parameterizedBy(returnType.toTypeName())
    }

    data class ResponseCodeMapperData(val code: Int, val type: KSType?, val mapper: KSType?, val assignable: Boolean) {
        fun responseMapperType(returnType: KSType): TypeName {
            if (type != null) {
                val typeName = type.toTypeName().copy(nullable = false)
                return httpClientResponseMapper.parameterizedBy(typeName)
            } else if (mapper != null) {
                if (mapper.declaration is KSClassDeclaration && mapper.declaration.typeParameters.isNotEmpty()) {
                    val typeArg = returnType.toTypeName().copy(false)
                    return mapper.declaration.let { it as KSClassDeclaration }.toClassName().parameterizedBy(mapper.declaration.typeParameters.map { typeArg })
                }
                return mapper.toTypeName()
            } else {
                val returnTypeName = returnType.toTypeName().copy(nullable = false)
                return httpClientResponseMapper.parameterizedBy(returnTypeName)
            }
        }
    }

    data class Interceptor(val type: TypeName, val tag: AnnotationSpec?)

    private fun parseInterceptor(it: KSAnnotation): Interceptor {
        val interceptorType = it.findValue<KSType>("value")!!.toTypeName()
        val interceptorTag = it.findValueNoDefault<KSType>("tag")
            ?.declaration
            ?.let { it as KSClassDeclaration }
            ?.toClassName()
            ?.toTagAnnotation()
        return Interceptor(interceptorType, interceptorTag)
    }
}

data class KSParameter(val typeParam: KSTypeParameter, val typeArg: KSTypeArgument)

private fun KSType.isEitherResponse(): Boolean {
    val responseType = if (this.isCompletionStage()) {
        this.arguments.firstOrNull()?.type?.resolve() ?: return false
    } else {
        this
    }
    if (responseType.declaration.qualifiedName?.asString() == "io.koraframework.common.Either") {
        return true
    }
    if (responseType.declaration.qualifiedName?.asString() != "io.koraframework.http.common.HttpResponseEntity") {
        return false
    }
    val bodyType = responseType.arguments.firstOrNull()?.type?.resolve() ?: return false
    return bodyType.declaration.qualifiedName?.asString() == "io.koraframework.common.Either"
}

private fun KSType.findSupertype(resolver: Resolver, targetClass: ClassName): KSType? {
    return this.findSupertype(resolver, targetClass, getTypeParams(this))
}

private fun KSType.findSupertype(
    resolver: Resolver,
    targetClass: ClassName,
    superTypes: List<KSParameter>,
): KSType? {
    val decl = this.declaration
    if (decl !is KSClassDeclaration) {
        return null
    }

    for (superType in decl.superTypes) {
        val supertypeResolved = superType.resolve()
        val supertypeDecl = supertypeResolved.declaration
        if (supertypeDecl is KSClassDeclaration && supertypeDecl.qualifiedName?.asString() == targetClass.canonicalName) {
            val enriched = enrich(resolver, supertypeResolved, superTypes)
            return enriched
        }

        val currentTypes = getTypeParams(supertypeResolved)
        val resultedTypes = combineParams(superTypes, currentTypes)

        val recursiveAttempt = supertypeResolved.findSupertype(resolver, targetClass, resultedTypes)
        if (recursiveAttempt != null) {
            return recursiveAttempt
        }
    }
    return null
}

private fun getTypeParams(type: KSType): MutableList<KSParameter> {
    val typeParams = mutableListOf<KSParameter>()
    if (type.declaration.typeParameters.isNotEmpty()) {
        for ((index, parameter) in type.declaration.typeParameters.withIndex()) {
            val typeArg = type.arguments[index]
            typeParams.add(KSParameter(parameter, typeArg))
        }
    }
    return typeParams
}

private fun combineParams(
    superTypes: List<KSParameter>,
    currentTypes: List<KSParameter>
): MutableList<KSParameter> {
    val result = mutableListOf<KSParameter>()
    for (currentType in currentTypes) {
        val initSize = result.size
        for (superType in superTypes) {
            if (superType.typeParam.qualifiedName?.asString() == currentType.typeArg.type?.resolve()?.declaration?.qualifiedName?.asString()) {
                result.add(KSParameter(currentType.typeParam, superType.typeArg))
                break
            }
        }
        if (result.size == initSize) {
            result.add(currentType)
        }
    }

    return result
}

private fun enrich(
    resolver: Resolver,
    type: KSType,
    superParams: List<KSParameter>
): KSType {
    if (type.arguments.isNotEmpty()) {
        val argsForReplace = mutableListOf<KSTypeArgument>()
        val argsReplaced = mutableListOf<KSTypeArgument>()
        for (currentArg in type.arguments) {
            if (currentArg.type == null) {
                continue
            }

            val curSize = argsReplaced.size

            val curArgTypeRef = currentArg.type!!
            val curArgType = curArgTypeRef.resolve()
            val curArgDec = curArgType.declaration
            if (curArgDec is KSClassDeclaration) {
                val enrichedCurArgType = enrich(resolver, curArgType, superParams)
                if (enrichedCurArgType != curArgType) {
                    val enrichedTypeRef = resolver.createKSTypeReferenceFromKSType(enrichedCurArgType)
                    val enrichedTypeArg = resolver.getTypeArgument(enrichedTypeRef, Variance.INVARIANT)
                    argsForReplace.add(enrichedTypeArg)
                    argsReplaced.add(enrichedTypeArg)
                }
            } else if (curArgDec is KSTypeParameter) {
                for (superParam in superParams) {
                    if (superParam.typeParam.qualifiedName?.asString() == curArgDec.qualifiedName?.asString()) {
                        argsForReplace.add(superParam.typeArg)
                        argsReplaced.add(superParam.typeArg)
                        break
                    }
                }
            }

            if (argsReplaced.size == curSize) {
                argsForReplace.add(currentArg)
            }
        }

        if (argsReplaced.isNotEmpty()) {
            return type.replace(argsForReplace)
        }
    }

    return type
}
