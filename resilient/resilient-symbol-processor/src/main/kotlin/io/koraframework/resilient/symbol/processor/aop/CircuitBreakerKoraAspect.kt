package io.koraframework.resilient.symbol.processor.aop

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.MemberName
import io.koraframework.aop.symbol.processor.KoraAspect
import io.koraframework.ksp.common.FunctionUtils.isFlow

class CircuitBreakerKoraAspect(val resolver: Resolver) : KoraAspect {

    companion object {
        private val ANNOTATION_TYPE = ClassName("io.koraframework.resilient.circuitbreaker.annotation", "CircuitBreakable")
        private val CIRCUIT_BREAKER = ClassName("io.koraframework.resilient.circuitbreaker", "CircuitBreaker")
        private val PERMITTED_EXCEPTION = ClassName("io.koraframework.resilient.circuitbreaker.exception", "CallNotPermittedException")
    }

    override fun getSupportedAnnotationTypes(): Set<String> {
        return setOf(ANNOTATION_TYPE.canonicalName)
    }

    override fun apply(ksFunction: KSFunctionDeclaration, superCall: String, aspectContext: KoraAspect.AspectContext): KoraAspect.ApplyResult {
        val circuitBreakerType = resolver.resolveContract(ksFunction, ANNOTATION_TYPE, CIRCUIT_BREAKER)

        val fieldCircuit = aspectContext.fieldFactory.constructorParam(circuitBreakerType, listOf())

        val body = if (ksFunction.isFlow()) {
            buildBodyFlow(ksFunction, superCall, fieldCircuit)
        } else {
            buildBodySync(ksFunction, superCall, fieldCircuit)
        }
        return KoraAspect.ApplyResult.MethodBody(body)
    }

    private fun buildBodySync(
        method: KSFunctionDeclaration, superCall: String, fieldCircuitBreaker: String
    ): CodeBlock {
        val superMethod = method.superCall(superCall)
        val methodCall = resultAssignment(method, superMethod)
        val returnCall = resultExpression(method)

        return CodeBlock.builder().add(
            """
            return try {
                %L.acquire()
                %L
                %L.releaseOnSuccess()
                %L
            } catch (e: %T) {
                throw e
            } catch (e: Throwable) {
                %L.releaseOnError(e)
                throw e
            }
            """.trimIndent(), fieldCircuitBreaker, methodCall, fieldCircuitBreaker,
            returnCall, PERMITTED_EXCEPTION, fieldCircuitBreaker
        ).build()
    }

    private fun buildBodyFlow(
        method: KSFunctionDeclaration, superCall: String, fieldCircuitBreaker: String
    ): CodeBlock {
        val flowMember = MemberName("kotlinx.coroutines.flow", "flow")
        val emitMember = MemberName("kotlinx.coroutines.flow", "emitAll")
        val superMethod = method.superCall(superCall)
        return CodeBlock.builder().add(
            """
            return %M {
                try {
                    %L.acquire()
                    %M(%L)
                    %L.releaseOnSuccess()
                } catch (e: %T) {
                    throw e
                } catch (e: Throwable) {
                    %L.releaseOnError(e)
                    throw e
                }
            }
            """.trimIndent(), flowMember, fieldCircuitBreaker, emitMember, superMethod.toString(),
            fieldCircuitBreaker, PERMITTED_EXCEPTION, fieldCircuitBreaker
        ).build()
    }
}
