package io.koraframework.resilient.annotation.processor.aop;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.koraframework.annotation.processor.common.MethodUtils;
import io.koraframework.aop.annotation.processor.KoraAspect;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static com.palantir.javapoet.CodeBlock.joining;
import static io.koraframework.resilient.annotation.processor.aop.ResilientAopUtils.checkReturnTypeSupported;
import static io.koraframework.resilient.annotation.processor.aop.ResilientAopUtils.resolveContract;

public class TimeoutKoraAspect implements KoraAspect {

    private static final ClassName ANNOTATION_TYPE = ClassName.get("io.koraframework.resilient.timeout.annotation", "Timeout");
    private static final ClassName TIMEOUT = ClassName.get("io.koraframework.resilient.timeout", "Timeouter");
    private static final ClassName EXHAUSTED_EXCEPTION = ClassName.get("io.koraframework.resilient.timeout.exception", "TimeoutExhaustedException");

    private final ProcessingEnvironment env;

    public TimeoutKoraAspect(ProcessingEnvironment env) {
        this.env = env;
    }

    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return Set.of(ANNOTATION_TYPE);
    }

    @Override
    public ApplyResult apply(ExecutableElement method, String superCall, AspectContext aspectContext) {
        checkReturnTypeSupported(method, ANNOTATION_TYPE);

        var timeoutType = resolveContract(env, method, ANNOTATION_TYPE, TIMEOUT);
        var fieldTimeout = aspectContext.fieldFactory().constructorParam(timeoutType, List.of());

        final CodeBlock body;
        if (MethodUtils.isCompletionStage(method)) {
            body = buildBodyCompletableStage(method, superCall, timeoutType.asElement().getSimpleName().toString(), fieldTimeout);
        } else {
            body = buildBodySync(method, superCall, fieldTimeout);
        }

        return new ApplyResult.MethodBody(body);
    }

    private CodeBlock buildBodySync(ExecutableElement method, String superCall, String timeoutName) {
        final CodeBlock superMethod = buildMethodCall(method, superCall);

        if (MethodUtils.isVoid(method)) {
            return CodeBlock.builder().add("""
                $L.execute(() -> {
                    $L;
                    return null;
                });
                """, timeoutName, superMethod.toString()).build();
        } else {
            return CodeBlock.builder().add("""
                return $L.execute(() -> $L);
                """, timeoutName, superMethod.toString()).build();
        }
    }

    private CodeBlock buildBodyCompletableStage(ExecutableElement method, String superCall, String timeoutName, String fieldTimeout) {
        final CodeBlock superMethod = buildMethodCall(method, superCall);

        return CodeBlock.builder().add("""
                return $L.toCompletableFuture()
                    .orTimeout($L.timeout().toMillis(), $T.MILLISECONDS)
                    .exceptionallyCompose(_e -> {
                      var _cause = _e;
                      if (_cause instanceof $T ce) {
                          _cause = ce.getCause();
                      }
                      if(_cause instanceof $T) {
                        return $T.failedFuture(new $T($S, "Timeout exceeded " + $L.timeout()));
                      } else {
                        return $T.failedFuture(_cause);
                      }
                    });""", superMethod.toString(), fieldTimeout, TimeUnit.class,
            CompletionException.class, TimeoutException.class, CompletableFuture.class,
            EXHAUSTED_EXCEPTION, timeoutName, fieldTimeout, CompletableFuture.class).build();
    }

    private CodeBlock buildMethodCall(ExecutableElement method, String call) {
        return method.getParameters().stream().map(p -> CodeBlock.of("$L", p)).collect(joining(", ", call + "(", ")"));
    }
}
