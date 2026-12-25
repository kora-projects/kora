package io.koraframework.cache.symbol.processor.aop

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import io.koraframework.aop.symbol.processor.KoraAspect
import io.koraframework.ksp.common.TagUtils.toTagAnnotation
import io.koraframework.cache.symbol.processor.CacheOperation
import io.koraframework.cache.symbol.processor.CacheOperationUtils
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.FunctionUtils.isCompletionStage
import io.koraframework.ksp.common.FunctionUtils.isFuture
import io.koraframework.ksp.common.FunctionUtils.isPublisher
import io.koraframework.ksp.common.FunctionUtils.isVoid
import io.koraframework.ksp.common.exception.ProcessingErrorException
import java.util.concurrent.CompletionStage
import java.util.concurrent.Future

@KspExperimental
abstract class AbstractAopCacheAspect : KoraAspect {

    private val executor = ClassName("java.util.concurrent", "Executor")
    private val cacheMode = ClassName("io.koraframework.cache.annotation", "CacheMode")

    protected fun getCacheOperation(annotation: ClassName, method: KSFunctionDeclaration, aspectContext: KoraAspect.AspectContext): CacheOperation {
        val unsupportedReturnType = when {
            method.isFuture() -> Future::class.java.toString()
            method.isCompletionStage() -> CompletionStage::class.java.toString()
            method.isPublisher() -> CommonClassNames.publisher.toString()
            else -> null
        }
        if (unsupportedReturnType != null) {
            throw ProcessingErrorException(unsupportedCacheReturnTypeError("@${annotation.simpleName}", method, unsupportedReturnType), method)
        }
        return CacheOperationUtils.getCacheOperation(method, aspectContext)
    }

    protected fun getCacheOperationWithResult(annotation: ClassName, method: KSFunctionDeclaration, aspectContext: KoraAspect.AspectContext): CacheOperation {
        if (method.isVoid()) {
            throw ProcessingErrorException(unsupportedCacheReturnTypeError("@${annotation.simpleName}", method, Void::class.java.toString()), method)
        }
        return getCacheOperation(annotation, method, aspectContext)
    }

    protected fun callCaches(operation: CacheOperation, cacheCall: (CacheOperation.CacheExecution, String) -> CodeBlock): CodeBlock {
        val builder = CodeBlock.builder()
        for ((i, cache) in operation.executions.withIndex()) {
            val keyField = "_key${i + 1}"
            builder.add("val %L = %L\n", keyField, cache.cacheKey!!.code)
            builder.add(callWithKey(cache, keyField) { cacheCall(cache, it) })
        }
        return builder.build()
    }

    protected fun callWithKey(cache: CacheOperation.CacheExecution, keyField: String, cacheCall: (String) -> CodeBlock): CodeBlock {
        return if (cache.cacheKey!!.type.type!!.resolve().isMarkedNullable) {
            CodeBlock.of("%L?.let { %L}\n", keyField, cacheCall("it"))
        } else {
            cacheCall(keyField)
        }
    }

    open fun getSuperMethod(method: KSFunctionDeclaration, superCall: String): String {
        return method.parameters.joinToString(", ", "$superCall(", ")")
    }

    fun getExecutorField(operation: CacheOperation, aspectContext: KoraAspect.AspectContext): String? {
        if (operation.executions.none { isAsync(it) }) {
            return null
        }

        return aspectContext.fieldFactory.constructorParam(executor, listOf(cacheMode.toTagAnnotation()))
    }

    fun isAsync(cache: CacheOperation.CacheExecution): Boolean {
        return cache.async && !cache.caffeine
    }

    fun cachePut(executorField: String?, cache: CacheOperation.CacheExecution, key: String, value: String): CodeBlock {
        return if (isAsync(cache)) {
            CodeBlock.of("%L.execute { %L.put(%L, %L) }\n", executorField, cache.field, key, value)
        } else {
            CodeBlock.of("%L.put(%L, %L)\n", cache.field, key, value)
        }
    }

    fun cacheInvalidate(executorField: String?, cache: CacheOperation.CacheExecution, key: String): CodeBlock {
        return if (isAsync(cache)) {
            CodeBlock.of("%L.execute { %L.invalidate(%L) }\n", executorField, cache.field, key)
        } else {
            CodeBlock.of("%L.invalidate(%L)\n", cache.field, key)
        }
    }

    fun cacheInvalidateAll(executorField: String?, cache: CacheOperation.CacheExecution): CodeBlock {
        return if (isAsync(cache)) {
            CodeBlock.of("%L.execute { %L.invalidateAll() }\n", executorField, cache.field)
        } else {
            CodeBlock.of("%L.invalidateAll()\n", cache.field)
        }
    }

    fun unsupportedCacheReturnTypeError(annotationName: String, method: KSFunctionDeclaration, returnType: String): String {
        val owner = method.parentDeclaration?.qualifiedName?.asString()
            ?: method.parentDeclaration?.simpleName?.asString()
            ?: "<unknown>"
        return """
            Invalid `$annotationName` method return type on `$owner#${method.simpleName.asString()}`.

            Cache AOP currently supports synchronous methods only.
            Unsupported return type: `$returnType`.

            Fix: change the method to return a regular value, or remove `$annotationName` from this method.
        """.trimIndent()
    }
}
