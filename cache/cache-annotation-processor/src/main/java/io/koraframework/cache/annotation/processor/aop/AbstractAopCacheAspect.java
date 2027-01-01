package io.koraframework.cache.annotation.processor.aop;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.koraframework.annotation.processor.common.TagUtils;
import io.koraframework.aop.annotation.processor.KoraAspect;
import io.koraframework.cache.annotation.processor.CacheOperation;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import java.util.List;
import java.util.concurrent.Executor;

import static com.palantir.javapoet.CodeBlock.joining;

abstract class AbstractAopCacheAspect implements KoraAspect {

    private static final ClassName EXECUTOR = ClassName.get(Executor.class);
    private static final ClassName CACHE_MODE = ClassName.get("io.koraframework.cache.annotation", "CacheMode");

    final ProcessingEnvironment env;

    AbstractAopCacheAspect(ProcessingEnvironment env) {
        this.env = env;
    }

    String declareKey(CodeBlock.Builder builder, CacheOperation operation, int cacheIndex) {
        var cacheKey = operation.executions().get(cacheIndex).cacheKey();
        for (int i = 0; i < cacheIndex; i++) {
            if (env.getTypeUtils().isSubtype(cacheKey.type(), operation.executions().get(i).cacheKey().type())) {
                return "_key" + (i + 1);
            }
        }

        var keyField = "_key" + (cacheIndex + 1);
        builder.add("var $L = ", keyField).addStatement(cacheKey.code());
        return keyField;
    }

    String lastMatchingKeyField(CacheOperation operation, int cacheIndex, int searchEnd) {
        var keyType = operation.executions().get(cacheIndex).cacheKey().type();
        var keyField = "_key" + (cacheIndex + 1);
        for (int i = 0; i < searchEnd; i++) {
            if (env.getTypeUtils().isSubtype(keyType, operation.executions().get(i).cacheKey().type())) {
                keyField = "_key" + (i + 1);
            }
        }
        return keyField;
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
