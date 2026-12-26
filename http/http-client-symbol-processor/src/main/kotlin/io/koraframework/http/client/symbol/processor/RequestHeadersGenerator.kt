package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.asClassName
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpCookie
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpHeaders
import io.koraframework.ksp.common.CommonClassNames.isCollection
import io.koraframework.ksp.common.CommonClassNames.isMap
import io.koraframework.ksp.common.exception.ProcessingErrorException

internal class RequestHeadersGenerator(private val converters: ParameterConverters) {

    fun addHeaders(b: CodeBlock.Builder, methodData: MethodData) {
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
                b.addStatement("_headers.add(_e.key, _e.value)", converters.converterName(methodData, it.parameter))
                b.endControlFlow()
            } else if (parameterType.isMap()) {
                addMapHeaders(b, methodData, it.parameter, parameterType, "@Header", "_k, ")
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

                if (!converters.requiresConverter(parameterType)) {
                    b.addStatement("_headers.add(%S, %N%L)", it.headerName, literalName, converters.toStringCall(parameterType))
                } else {
                    b.addStatement("_headers.add(%S, this.%N.convert(%N))", it.headerName, converters.converterName(methodData, it.parameter), literalName)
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
                addMapHeaders(b, methodData, it.parameter, parameterType, "@Cookie", "\"Cookie\", _k + \"=\" + ")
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

                if (!converters.requiresConverter(parameterType)) {
                    b.addStatement("_headers.add(\"Cookie\", \"%L=\" + %N%L)", it.name, literalName, converters.toStringCall(parameterType))
                } else {
                    b.addStatement("_headers.add(\"Cookie\", \"%L=\" + this.%N.convert(%N))", it.name, converters.converterName(methodData, it.parameter), literalName)
                }

                if (iterable) {
                    b.endControlFlow().add("\n")
                }
            }

            if (nullable) {
                b.endControlFlow()
            }
        }
    }

    private fun addMapHeaders(b: CodeBlock.Builder, methodData: MethodData, parameter: KSValueParameter, parameterType: KSType, annotation: String, valuePrefix: String) {
        val keyType = parameterType.arguments[0].type?.resolveUnaliased()
        if (!keyType!!.isClass(String::class.asClassName())) {
            throw ProcessingErrorException(mapKeyError(annotation, keyType.toString()), methodData.declaration)
        }

        b.beginControlFlow("%L.forEach { _k, _v -> ", parameter.name!!.asString())
            .beginControlFlow("if(!_k.isNullOrBlank())")

        val argType = parameterType.arguments[1].type?.resolveUnaliased()!!
        if (argType.isMarkedNullable) {
            b.beginControlFlow("if(_v != null)")
        }

        if (!converters.requiresConverter(argType)) {
            b.addStatement("_headers.add(${valuePrefix}_v%L)", converters.toStringCall(argType))
        } else {
            b.addStatement("_headers.add(${valuePrefix}this.%L.convert(_v))", converters.converterName(methodData, parameter))
        }

        if (argType.isMarkedNullable) {
            b.endControlFlow()
        }
        b.endControlFlow().endControlFlow()
    }
}
