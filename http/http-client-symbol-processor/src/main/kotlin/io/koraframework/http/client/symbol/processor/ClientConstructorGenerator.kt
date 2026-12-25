package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isOpen
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.toTypeParameterResolver
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClient
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientAnnotation
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientRequestMapper
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientTelemetryFactory
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpRoute
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.interceptWithClassName
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.interceptWithContainerClassName
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.KspCommonUtils.findRepeatableAnnotation
import io.koraframework.ksp.common.TagUtils.addTag
import io.koraframework.ksp.common.TagUtils.toTagAnnotation
import java.net.URI

internal class ClientConstructorGenerator(private val converters: ParameterConverters) {

    private data class Interceptor(val type: TypeName, val tag: AnnotationSpec?)

    fun buildConstructor(tb: TypeSpec.Builder, declaration: KSClassDeclaration, methods: List<MethodData>): FunSpec {
        val parameterConverters = converters.parse(methods)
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
        val addedInterceptorsMap = HashMap<Interceptor, String>()
        val builder = FunSpec.constructorBuilder()
            .addParameter(clientParameter.build())
            .addParameter("config", ClassName(packageName, configClassName))
            .addParameter(telemetryParameter.build())
        parameterConverters.forEach { (converterName, converterType) ->
            tb.addProperty(PropertySpec.builder(converterName, converterType, KModifier.PRIVATE).initializer(converterName).build())
            builder.addParameter(converterName, converterType)
        }
        builder.addStatement("this.rootUrl = config.url()")

        for (classInterceptor in classInterceptors) {
            addInterceptorParameter(classInterceptor, addedInterceptorsMap, builder)
        }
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
                tb.addProperty(PropertySpec.builder(paramName, requestMapperType, KModifier.PRIVATE).initializer(paramName).build())
                builder.addParameter(constructorParameter.build())
            }
            if (methodData.responseMapper?.mapper != null) {
                val responseMapperName = method.simpleName.asString() + "ResponseMapper"
                val responseMapperTypeName = methodData.responseMapper.mapper!!.toTypeName()
                addResponseMapper(responseMapperName, methodData.responseMapper.mapper, responseMapperTypeName, methodData, tb, builder)
            } else if (methodData.codeMappers.isEmpty()) {
                if (methodData.returnType.declaration.qualifiedName?.asString() != "kotlin.Unit") {
                    val responseMapperName = method.simpleName.asString() + "ResponseMapper"
                    val responseMapperTypeName = methodData.responseMapperType()
                    addResponseMapper(responseMapperName, methodData.responseMapper?.mapper, responseMapperTypeName, methodData, tb, builder)
                }
            } else {
                for (codeMapper in methodData.codeMappers) {
                    val responseMapperName = method.simpleName.asString() + (if (codeMapper.code > 0) codeMapper.code else "Default").toString() + "ResponseMapper"
                    val responseMapperType = codeMapper.responseMapperType(method.returnType!!.resolve())
                    addResponseMapper(responseMapperName, codeMapper.mapper, responseMapperType, methodData, tb, builder)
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
                    addInterceptorParameter(methodInterceptor, addedInterceptorsMap, builder)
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
        return builder.build()
    }

    private fun addInterceptorParameter(interceptor: Interceptor, parameterNames: MutableMap<Interceptor, String>, builder: FunSpec.Builder) {
        if (parameterNames.containsKey(interceptor)) {
            return
        }
        val name = "_interceptor${parameterNames.size + 1}"
        val parameter = ParameterSpec.builder(name, interceptor.type)
        if (interceptor.tag != null) {
            parameter.addAnnotation(interceptor.tag)
        }
        builder.addParameter(parameter.build())
        parameterNames[interceptor] = name
    }

    private fun addResponseMapper(
        mapperName: String,
        mapperType: KSType?,
        mapperTypeName: TypeName,
        methodData: MethodData,
        tb: TypeSpec.Builder,
        builder: FunSpec.Builder
    ) {
        val declaration = mapperType?.declaration
        if (declaration is KSClassDeclaration && !declaration.isOpen() && declaration.getConstructors().count() == 1 && declaration.getConstructors().first().parameters.isEmpty()) {
            tb.addProperty(PropertySpec.builder(mapperName, mapperTypeName, KModifier.PRIVATE).initializer("%T()", declaration.toClassName()).build())
            return
        }
        val mapperParameter = ParameterSpec.builder(mapperName, mapperTypeName)
        val responseMapperTags = methodData.responseMapper?.toTagAnnotation()
        if (responseMapperTags != null) {
            mapperParameter.addAnnotation(responseMapperTags)
        }
        tb.addProperty(PropertySpec.builder(mapperName, mapperTypeName, KModifier.PRIVATE).initializer("%L", mapperName).build())
        builder.addParameter(mapperParameter.build())
    }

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
