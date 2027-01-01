package io.koraframework.resilient.annotation.processor.aop;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.MethodUtils;
import io.koraframework.aop.annotation.processor.KoraAspect;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static com.palantir.javapoet.CodeBlock.joining;
import static io.koraframework.resilient.annotation.processor.aop.ResilientAopUtils.checkReturnTypeSupported;
import static io.koraframework.resilient.annotation.processor.aop.ResilientAopUtils.resolveContract;

public class CircuitBreakerKoraAspect implements KoraAspect {

    private static final ClassName ANNOTATION_TYPE = ClassName.get("io.koraframework.resilient.circuitbreaker.annotation", "CircuitBreakable");
    private static final ClassName CIRCUIT_BREAKER = ClassName.get("io.koraframework.resilient.circuitbreaker", "CircuitBreaker");
    private static final ClassName PERMITTED_EXCEPTION = ClassName.get("io.koraframework.resilient.circuitbreaker.exception", "CallNotPermittedException");

    private final ProcessingEnvironment env;

    public CircuitBreakerKoraAspect(ProcessingEnvironment env) {
        this.env = env;
    }

    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return Set.of(ANNOTATION_TYPE);
    }

    @Override
    public ApplyResult apply(ExecutableElement method, String superCall, AspectContext aspectContext) {
        checkReturnTypeSupported(method, ANNOTATION_TYPE);

        var circuitType = resolveContract(env, method, ANNOTATION_TYPE, CIRCUIT_BREAKER);
        final String fieldCircuit = aspectContext.fieldFactory().constructorParam(circuitType, java.util.List.of());

        final CodeBlock body;
        if (MethodUtils.isCompletionStage(method)) {
            body = buildBodyCompletableStage(method, superCall, fieldCircuit);
        } else {
            body = buildBodySync(method, superCall, fieldCircuit);
        }

        return new ApplyResult.MethodBody(body);
    }

    private CodeBlock buildBodySync(ExecutableElement method, String superCall, String cbField) {
        final CodeBlock superMethod = buildMethodCall(method, superCall);
        final CodeBlock methodCall = MethodUtils.isVoid(method)
            ? superMethod
            : CodeBlock.of("var _result = $L", superMethod.toString());

        final CodeBlock returnCall = MethodUtils.isVoid(method)
            ? CodeBlock.of("return")
            : CodeBlock.of("return _result");

        return CodeBlock.builder().add("""
            try {
                $L.acquire();
                $L;
                $L.releaseOnSuccess();
                $L;
            } catch ($T _e) {
                throw _e;
            } catch (Throwable _e) {
                $L.releaseOnError(_e);
                throw _e;
            }
            """, cbField, methodCall.toString(), cbField, returnCall.toString(), PERMITTED_EXCEPTION, cbField).build();
    }

    private CodeBlock buildBodyCompletableStage(ExecutableElement method, String superCall, String cbField) {
        final CodeBlock superMethod = buildMethodCall(method, superCall);

        return CodeBlock.builder().add("""
            try {
                $L.acquire();
                return $L.whenComplete((_r, _e) -> {
                    if (_e != null) {
                        if (_e instanceof $T ce) {
                            _e = ce.getCause();
                        }
                        $L.releaseOnError(_e);
                    } else {
                        $L.releaseOnSuccess();
                    }
                });
            } catch ($T _e) {
                return $T.failedFuture(_e);
            } catch (Throwable _e) {
                $L.releaseOnError(_e);
                throw _e;
            }
            """, cbField, superMethod, CompletionException.class, cbField, cbField, PERMITTED_EXCEPTION, CompletableFuture.class, cbField).build();
    }

    private CodeBlock buildMethodCall(ExecutableElement method, String call) {
        return method.getParameters().stream().map(p -> CodeBlock.of("$L", p)).collect(joining(", ", call + "(", ")"));
    }
}
