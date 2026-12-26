package io.koraframework.cache.symbol.processor.aop

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.squareup.kotlinpoet.CodeBlock
import io.koraframework.aop.symbol.processor.KoraAspect
import io.koraframework.cache.symbol.processor.CacheOperation
import io.koraframework.cache.symbol.processor.CacheOperationUtils.Companion.ANNOTATION_CACHE_PUT
import io.koraframework.cache.symbol.processor.CacheOperationUtils.Companion.ANNOTATION_CACHE_PUTS

@KspExperimental
class CachePutAopKoraAspect(private val resolver: Resolver) : AbstractAopCacheAspect() {

    override fun getSupportedAnnotationTypes(): Set<String> {
        return setOf(ANNOTATION_CACHE_PUT.canonicalName, ANNOTATION_CACHE_PUTS.canonicalName)
    }

    override fun apply(ksFunction: KSFunctionDeclaration, superCall: String, aspectContext: KoraAspect.AspectContext): KoraAspect.ApplyResult {
        val operation = getCacheOperationWithResult(ANNOTATION_CACHE_PUT, ksFunction, aspectContext)
        val body = buildBodySync(ksFunction, operation, superCall, aspectContext)
        return KoraAspect.ApplyResult.MethodBody(body)
    }

    private fun buildBodySync(
        method: KSFunctionDeclaration,
        operation: CacheOperation,
        superCall: String,
        aspectContext: KoraAspect.AspectContext,
    ): CodeBlock {
        val superMethod = getSuperMethod(method, superCall)
        val executorField = getExecutorField(operation, aspectContext)
        val builder = CodeBlock.builder()

        // cache super method
        builder.add("val _value = %L\n", superMethod)

        // cache put
        builder.add(callCaches(operation) { cache, key -> cachePut(executorField, cache, key, "_value") })

        return builder.add("return _value").build()
    }
}
