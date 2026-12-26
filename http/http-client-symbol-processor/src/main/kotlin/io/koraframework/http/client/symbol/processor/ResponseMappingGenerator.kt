package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Nullability
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientDecoderException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientResponseException
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientUnknownException
import io.koraframework.ksp.common.CommonClassNames.isCompletionStage
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.resolveToUnderlying
import java.io.Closeable
import java.util.concurrent.ExecutionException

internal class ResponseMappingGenerator(resolver: Resolver) {

    private val closeable = resolver.getClassDeclarationByName(Closeable::class.qualifiedName!!)!!.asStarProjectedType()

    fun addResponse(b: CodeBlock.Builder, methodData: MethodData) {
        val resolvedReturnType = methodData.declaration.returnType!!.resolveToUnderlying()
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
        addMappedResult(b, methodData, returnStatement, resolvedReturnType.isMarkedNullable)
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
    }

    private fun addMappedResult(b: CodeBlock.Builder, methodData: MethodData, returnStatement: String, isNullableResult: Boolean) {
        val method = methodData.declaration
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
    }

    // "!!" on a mapper whose apply() is declared non-null in Kotlin produces an "unnecessary non-null assertion" warning
    private fun notNullAssertion(mapper: KSType?): String {
        val apply = (mapper?.declaration as? KSClassDeclaration)?.getAllFunctions()
            ?.firstOrNull { it.simpleName.asString() == "apply" && it.parameters.size == 1 }
        val returnType = apply?.returnType?.resolve() ?: return "!!"
        return if (returnType.declaration !is KSTypeParameter && returnType.nullability == Nullability.NOT_NULL) "" else "!!"
    }

    private fun KSType.isStreamingResponse(): Boolean =
        when (declaration.qualifiedName?.asString()) {
            "io.koraframework.http.common.HttpResponseEntity", "io.koraframework.common.Either" ->
                arguments.firstOrNull()?.type?.resolveToUnderlying()?.isStreamingResponse() == true
            else -> closeable.isAssignableFrom(makeNotNullable())
        }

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

    private fun CodeBlock.Builder.decodeTry(applyStatement: String, vararg args: Any) {
        controlFlow("try") {
            addStatement(applyStatement, *args)
            nextControlFlow("catch (_e: %T)", httpClientException)
            addStatement("throw _e")
            nextControlFlow("catch (_e: Exception)")
            addStatement("throw %T(_e)", httpClientDecoderException)
        }
    }
}
