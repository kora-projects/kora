package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.ksp.toAnnotationSpec
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpBody
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClient
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientEncoderException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientRequest
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpHeaders
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.CommonAopUtils.extendsKeepAopAll
import io.koraframework.ksp.common.CommonAopUtils.overridingKeepAop
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.FunctionUtils.isSuspend
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.exception.ProcessingErrorException
import java.net.URI
import java.time.Duration

class ClientClassGenerator(private val resolver: Resolver) {

    private val methodParser = ClientMethodParser(resolver)
    private val converters = ParameterConverters(resolver)
    private val constructorGenerator = ClientConstructorGenerator(converters)
    private val requestUri = RequestUriGenerator(converters)
    private val requestHeaders = RequestHeadersGenerator(converters)
    private val responseMapping = ResponseMappingGenerator(resolver)

    fun generate(declaration: KSClassDeclaration): TypeSpec {
        val typeName = declaration.clientName()
        val methods = methodParser.parseMethods(declaration)
        val builder = declaration.extendsKeepAopAll(typeName, resolver)
            .generated(ClientClassGenerator::class)

        declaration.findAnnotation(CommonClassNames.root)
            ?.let { builder.addAnnotation(it.toAnnotationSpec()) }

        declaration.findAnnotation(CommonClassNames.component)
            ?.let { builder.addAnnotation(it.toAnnotationSpec()) }

        builder.primaryConstructor(constructorGenerator.buildConstructor(builder, declaration, methods))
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

        val bodyParameter = methodData.parameters.filterIsInstance<Parameter.BodyParameter>().firstOrNull()

        requestUri.addUri(b, methodData)
        b.add("\n\n")
        requestHeaders.addHeaders(b, methodData)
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

        responseMapping.addResponse(b, methodData)
        return m.addCode(b.build()).build()
    }
}
