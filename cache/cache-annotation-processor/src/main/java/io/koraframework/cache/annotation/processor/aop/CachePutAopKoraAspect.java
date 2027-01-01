package io.koraframework.cache.annotation.processor.aop;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.MethodUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.cache.annotation.processor.CacheOperation;
import io.koraframework.cache.annotation.processor.CacheOperationUtils;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.PrimitiveType;
import java.util.Optional;
import java.util.Set;

public class CachePutAopKoraAspect extends AbstractAopCacheAspect {

    private static final ClassName ANNOTATION_CACHE_PUT = ClassName.get("io.koraframework.cache.annotation", "CachePut");
    private static final ClassName ANNOTATION_CACHE_PUTS = ClassName.get("io.koraframework.cache.annotation", "CachePuts");

    public CachePutAopKoraAspect(ProcessingEnvironment env) {
        super(env);
    }

    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return Set.of(ANNOTATION_CACHE_PUT, ANNOTATION_CACHE_PUTS);
    }

    @Override
    public ApplyResult apply(ExecutableElement method, String superCall, AspectContext aspectContext) {
        if (MethodUtils.isPublisher(method)) {
            throw new ProcessingErrorException(CacheAopErrors.unsupportedReturnTypeError("@CachePut", method, CommonClassNames.publisher), method);
        } else if (MethodUtils.isFuture(method)) {
            throw new ProcessingErrorException(CacheAopErrors.unsupportedReturnTypeError("@CachePut", method, method.getReturnType()), method);
        } else if (MethodUtils.isVoid(method)) {
            throw new ProcessingErrorException(CacheAopErrors.voidReturnTypeError("@CachePut", method), method);
        }

        final CacheOperation operation = CacheOperationUtils.getCacheOperation(method, env, aspectContext);
        final CodeBlock body = buildBodySync(method, operation, superCall, aspectContext);
        return new ApplyResult.MethodBody(body);
    }

    private CodeBlock getSyncBlock(ExecutableElement method, CacheOperation operation, String executorField) {
        final CodeBlock.Builder builder = CodeBlock.builder();

        final boolean isOptionalMethod = MethodUtils.isOptional(method);
        final boolean isOptionalMethodSkip = isOptionalMethod && operation.executions().stream().noneMatch(this::isCacheOptional);
        final boolean isOptionalCacheAny = operation.executions().stream().anyMatch(this::isCacheOptional);

        final boolean isPrimitive = method.getReturnType() instanceof PrimitiveType;
        if (isOptionalMethodSkip) {
            builder.beginControlFlow("_value.ifPresent(_v ->");
        } else if (!isPrimitive && isOptionalMethod) {
            builder.beginControlFlow("if(_value != null)");
        }

        // create keys
        for (int i = 0; i < operation.executions().size(); i++) {
            declareKey(builder, operation, i);
        }

        // cache put
        for (int i = 0; i < operation.executions().size(); i++) {
            var cache = operation.executions().get(i);

            var putKeyField = lastMatchingKeyField(operation, i, i);

            if (isOptionalMethodSkip) {
                builder.add(cachePut(executorField, cache, putKeyField, "_v"));
            } else if (isOptionalMethod && !isCacheOptional(cache)) {
                builder.beginControlFlow("_value.ifPresent(_v ->");
                builder.add(cachePut(executorField, cache, putKeyField, "_v"));
                builder.endControlFlow(")");
            } else if (!isOptionalMethod && isCacheOptional(cache)) {
                builder.add(cachePut(executorField, cache, putKeyField, "java.util.Optional.ofNullable(_value)"));
            } else {
                builder.add(cachePut(executorField, cache, putKeyField, "_value"));
            }
        }

        if (isOptionalMethodSkip) {
            builder.endControlFlow(")");
        } else if (!isPrimitive && isOptionalMethod) {
            builder.endControlFlow();
        }

        return builder.add("return _value;").build();
    }

    private boolean isCacheOptional(CacheOperation.CacheExecution execution) {
        return CommonUtils.isOptional(execution.superType().getTypeArguments().get(1));
    }

    private CodeBlock buildBodySync(ExecutableElement method,
                                    CacheOperation operation,
                                    String superCall,
                                    AspectContext aspectContext) {
        final String superMethod = getSuperMethod(method, superCall);
        final String executorField = getExecutorField(operation, aspectContext);

        // cache variables
        final CodeBlock.Builder builder = CodeBlock.builder();

        // cache super method
        builder.add("var _value = $L;\n", superMethod);
        builder.add(getSyncBlock(method, operation, executorField));
        return builder.build();
    }

}
