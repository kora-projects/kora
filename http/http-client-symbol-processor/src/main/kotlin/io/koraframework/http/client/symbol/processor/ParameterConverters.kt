package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpCookie
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpHeaders
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.stringParameterConverter
import io.koraframework.ksp.common.CommonClassNames.isCollection
import io.koraframework.ksp.common.CommonClassNames.isMap

internal class ParameterConverters(private val resolver: Resolver) {

    fun parse(methods: List<MethodData>): Map<String, ParameterizedTypeName> {
        val result = hashMapOf<String, ParameterizedTypeName>()
        for (method in methods) {
            for (parameter in method.parameters) {
                when (parameter) {
                    is Parameter.PathParameter -> {
                        val parameterType = parameter.parameter.type.resolve()
                        if (requiresConverter(parameterType)) {
                            result.put(converterName(method, parameter.parameter), converterTypeName(parameterType))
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
                            result.put(converterName(method, parameter.parameter), converterTypeName(parameterType))
                        }
                    }

                    is Parameter.HeaderParameter -> addConverter(result, method, parameter.parameter, httpHeaders)

                    is Parameter.CookieParameter -> addConverter(result, method, parameter.parameter, httpCookie)
                }
            }
        }
        return result
    }

    private fun addConverter(result: MutableMap<String, ParameterizedTypeName>, method: MethodData, parameter: KSValueParameter, typeWithoutConverter: ClassName) {
        var type = parameter.type.resolveUnaliased()
        if (type.isCollection()) {
            type = type.arguments[0].type?.resolveUnaliased() ?: return
        } else if (type.isMap()) {
            type = type.arguments[1].type?.resolveUnaliased() ?: return
        }

        if (requiresConverter(type) && !type.isClass(typeWithoutConverter)) {
            result.put(converterName(method, parameter), converterTypeName(type))
        }
    }

    fun requiresConverter(type: KSType): Boolean {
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

    fun toStringCall(type: KSType): String {
        return if (type.makeNotNullable() == resolver.builtIns.stringType) "" else ".toString()"
    }

    fun converterName(methodData: MethodData, parameter: KSValueParameter): String {
        val parameterIndex = methodData.declaration.parameters.indexOfFirst { it.name?.asString() == parameter.name?.asString() }
        return methodData.declaration.simpleName.asString() + "_" + parameterIndex + "Converter"
    }

    private fun converterTypeName(type: KSType): ParameterizedTypeName {
        return stringParameterConverter.parameterizedBy(type.makeNotNullable().toTypeName())
    }
}
