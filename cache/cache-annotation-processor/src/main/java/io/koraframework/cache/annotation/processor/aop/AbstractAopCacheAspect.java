package io.koraframework.cache.annotation.processor.aop;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.MethodUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.annotation.processor.common.TagUtils;
import io.koraframework.aop.annotation.processor.KoraAspect;
import io.koraframework.cache.annotation.processor.CacheOperation;
import io.koraframework.cache.annotation.processor.CacheOperationUtils;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import java.util.List;
import java.util.concurrent.Executor;

import static com.palantir.javapoet.CodeBlock.joining;

abstract class AbstractAopCacheAspect implements KoraAspect {

    private static final ClassName EXECUTOR = ClassName.get(Executor.class);
    private static final ClassName CACHE_MODE = ClassName.get("io.koraframework.cache.annotation", "CacheMode");

    private final ProcessingEnvironment env;

    AbstractAopCacheAspect(ProcessingEnvironment env) {
        this.env = env;
    }

    CacheOperation getCacheOperation(String annotation, ExecutableElement method, AspectContext aspectContext) {
        if (MethodUtils.isPublisher(method)) {
            throw new ProcessingErrorException(CacheAopErrors.unsupportedReturnTypeError(annotation, method, CommonClassNames.publisher), method);
        } else if (MethodUtils.isFuture(method)) {
            throw new ProcessingErrorException(CacheAopErrors.unsupportedReturnTypeError(annotation, method, method.getReturnType()), method);
        }
        return CacheOperationUtils.getCacheOperation(method, this.env, aspectContext);
    }

    CacheOperation getCacheOperationWithResult(String annotation, ExecutableElement method, AspectContext aspectContext) {
        if (MethodUtils.isVoid(method)) {
            throw new ProcessingErrorException(CacheAopErrors.voidReturnTypeError(annotation, method), method);
        }
        return this.getCacheOperation(annotation, method, aspectContext);
    }

    String getKeyField(CacheOperation operation, int cacheIndex) {
        var keyType = operation.executions().get(cacheIndex).cacheKey().type();
        for (int i = 0; i < cacheIndex; i++) {
            if (this.env.getTypeUtils().isSubtype(keyType, operation.executions().get(i).cacheKey().type())) {
                return "_key" + (i + 1);
            }
        }
        return "_key" + (cacheIndex + 1);
    }

    CodeBlock createKeys(CacheOperation operation) {
        var builder = CodeBlock.builder();
        for (int i = 0; i < operation.executions().size(); i++) {
            var keyField = "_key" + (i + 1);
            if (keyField.equals(this.getKeyField(operation, i))) {
                builder.add("var $L = ", keyField).addStatement(operation.executions().get(i).cacheKey().code());
            }
        }
        return builder.build();
    }

    String getSuperMethod(ExecutableElement method, String superCall) {
        return method.getParameters().stream()
            .map(p -> CodeBlock.of("$L", p))
            .collect(joining(", ", superCall + "(", ")")).toString();
    }

    String getExecutorField(CacheOperation operation, AspectContext aspectContext) {
        if (operation.executions().stream().noneMatch(this::isAsync)) {
            return null;
        }

        return aspectContext.fieldFactory().constructorParam(EXECUTOR, List.of(TagUtils.makeAnnotationSpec(CACHE_MODE)));
    }

    boolean isAsync(CacheOperation.CacheExecution cache) {
        return cache.async() && !cache.caffeine();
    }

    CodeBlock cachePut(String executorField, CacheOperation.CacheExecution cache, String key, String value) {
        if (isAsync(cache)) {
            return CodeBlock.of("$L.execute(() -> $L.put($L, $L));\n", executorField, cache.field(), key, value);
        }

        return CodeBlock.of("$L.put($L, $L);\n", cache.field(), key, value);
    }

    CodeBlock cacheInvalidate(String executorField, CacheOperation.CacheExecution cache, String key) {
        if (isAsync(cache)) {
            return CodeBlock.of("$L.execute(() -> $L.invalidate($L));\n", executorField, cache.field(), key);
        }

        return CodeBlock.of("$L.invalidate($L);\n", cache.field(), key);
    }

    CodeBlock cacheInvalidateAll(String executorField, CacheOperation.CacheExecution cache) {
        if (isAsync(cache)) {
            return CodeBlock.of("$L.execute(() -> $L.invalidateAll());\n", executorField, cache.field());
        }

        return CodeBlock.of("$L.invalidateAll();\n", cache.field());
    }
}
