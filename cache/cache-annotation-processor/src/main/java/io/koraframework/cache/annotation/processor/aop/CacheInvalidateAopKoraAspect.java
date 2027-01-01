package io.koraframework.cache.annotation.processor.aop;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.MethodUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.cache.annotation.processor.CacheOperation;
import io.koraframework.cache.annotation.processor.CacheOperationUtils;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import java.util.Set;

import static io.koraframework.cache.annotation.processor.CacheOperationUtils.ANNOTATION_CACHE_INVALIDATE;
import static io.koraframework.cache.annotation.processor.CacheOperationUtils.ANNOTATION_CACHE_INVALIDATES;

public class CacheInvalidateAopKoraAspect extends AbstractAopCacheAspect {

    public CacheInvalidateAopKoraAspect(ProcessingEnvironment env) {
        super(env);
    }

    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return Set.of(ANNOTATION_CACHE_INVALIDATE, ANNOTATION_CACHE_INVALIDATES);
    }

    @Override
    public ApplyResult apply(ExecutableElement method, String superCall, AspectContext aspectContext) {
        if (MethodUtils.isPublisher(method)) {
            throw new ProcessingErrorException(CacheAopErrors.unsupportedReturnTypeError("@CacheInvalidate", method, CommonClassNames.publisher), method);
        } else if (MethodUtils.isFuture(method)) {
            throw new ProcessingErrorException(CacheAopErrors.unsupportedReturnTypeError("@CacheInvalidate", method, method.getReturnType()), method);
        }

        final CacheOperation operation = CacheOperationUtils.getCacheOperation(method, env, aspectContext);
        final CodeBlock body = buildBodySync(method, operation, superCall, aspectContext);
        return new ApplyResult.MethodBody(body);
    }

    private CodeBlock getSyncBlock(ExecutableElement method, CacheOperation operation, String executorField) {
        // cache variables
        var builder = CodeBlock.builder();

        // create keys
        for (int i = 0; i < operation.executions().size(); i++) {
            declareKey(builder, operation, i);
        }

        // cache invalidate
        for (int i = 0; i < operation.executions().size(); i++) {
            var cache = operation.executions().get(i);

            builder.add(cacheInvalidate(executorField, cache, lastMatchingKeyField(operation, i, i)));
        }

        return builder.build();
    }

    private CodeBlock buildBodySync(ExecutableElement method,
                                    CacheOperation operation,
                                    String superCall,
                                    AspectContext aspectContext) {
        final String superMethod = getSuperMethod(method, superCall);
        final String executorField = getExecutorField(operation, aspectContext);

        // cache variables
        var builder = CodeBlock.builder();

        // cache super method
        if (MethodUtils.isVoid(method)) {
            builder.addStatement(superMethod);
        } else {
            builder.add("var value = ").addStatement(superMethod);
        }

        builder.add(getSyncBlock(method, operation, executorField));

        if (!MethodUtils.isVoid(method)) {
            builder.addStatement("return value");
        }

        return builder.build();
    }
}
