package io.koraframework.resilient.annotation.processor.aop;

import com.palantir.javapoet.ClassName;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.MethodUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.Objects;

final class ResilientAopUtils {

    private ResilientAopUtils() {}

    static void checkReturnTypeSupported(ExecutableElement method, ClassName annotationType) {
        if (MethodUtils.isPublisher(method)) {
            throw new ProcessingErrorException(ResilientAopErrors.unsupportedReturnTypeError("@" + annotationType.simpleName(), method, CommonClassNames.publisher), method);
        } else if (MethodUtils.isFuture(method)) {
            throw new ProcessingErrorException(ResilientAopErrors.unsupportedReturnTypeError("@" + annotationType.simpleName(), method, method.getReturnType()), method);
        }
    }

    static DeclaredType resolveContract(ProcessingEnvironment env, ExecutableElement method, ClassName annotationType, ClassName baseContract) {
        var annotation = AnnotationUtils.findAnnotation(method, annotationType);
        var contract = Objects.requireNonNull(AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(annotation, "value"));
        var baseContractType = env.getElementUtils().getTypeElement(baseContract.canonicalName()).asType();
        if (!env.getTypeUtils().isAssignable(contract, baseContractType)) {
            throw new ProcessingErrorException(ResilientAopErrors.invalidResilientContractError("@" + annotationType.simpleName(), method, baseContract.canonicalName()), method);
        }

        return env.getTypeUtils().getDeclaredType((TypeElement) env.getTypeUtils().asElement(contract));
    }
}
