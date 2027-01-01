package io.koraframework.resilient.annotation.processor.aop;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.koraframework.annotation.processor.common.MethodUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.aop.annotation.processor.KoraAspect;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import java.util.List;
import java.util.Set;

import static com.palantir.javapoet.CodeBlock.joining;
import static io.koraframework.resilient.annotation.processor.aop.ResilientAopUtils.checkReturnTypeSupported;
import static io.koraframework.resilient.annotation.processor.aop.ResilientAopUtils.resolveContract;

public class RateLimitKoraAspect implements KoraAspect {

    private static final ClassName ANNOTATION_TYPE = ClassName.get("io.koraframework.resilient.ratelimiter.annotation", "RateLimited");
    private static final ClassName RATE_LIMITER = ClassName.get("io.koraframework.resilient.ratelimiter", "RateLimiter");
    private static final ClassName EXCEEDED_EXCEPTION = ClassName.get("io.koraframework.resilient.ratelimiter.exception", "RateLimitExceededException");

    private final ProcessingEnvironment env;

    public RateLimitKoraAspect(ProcessingEnvironment env) {
        this.env = env;
    }

    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return Set.of(ANNOTATION_TYPE);
    }

    @Override
    public ApplyResult apply(ExecutableElement method, String superCall, AspectContext aspectContext) {
        checkReturnTypeSupported(method, ANNOTATION_TYPE);
        if (MethodUtils.isCompletionStage(method)) {
            throw new ProcessingErrorException(ResilientAopErrors.unsupportedReturnTypeError("@RateLimited", method, method.getReturnType()), method);
        }

        var rateLimiterType = resolveContract(env, method, ANNOTATION_TYPE, RATE_LIMITER);
        var fieldRateLimiter = aspectContext.fieldFactory().constructorParam(rateLimiterType, List.of());

        return new ApplyResult.MethodBody(buildBodySync(method, superCall, fieldRateLimiter));
    }

    private CodeBlock buildBodySync(ExecutableElement method, String superCall, String rlField) {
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
                $L;
            } catch ($T _e) {
                throw _e;
            } catch (Throwable _e) {
                throw _e;
            }
            """, rlField, methodCall.toString(), returnCall.toString(), EXCEEDED_EXCEPTION).build();
    }

    private CodeBlock buildMethodCall(ExecutableElement method, String call) {
        return method.getParameters().stream()
            .map(p -> CodeBlock.of("$L", p))
            .collect(joining(", ", call + "(", ")"));
    }
}
