package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.CommonUtils;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;
import java.util.List;

record MethodData(
    ExecutableElement element,
    ExecutableType type,
    TypeName returnType,
    CommonUtils.@Nullable MappingData responseMapper,
    List<ResponseCodeMapperData> codeMappers,
    List<Parameter> parameters) {

    TypeMirror parameterType(VariableElement parameter) {
        return this.type.getParameterTypes().get(this.element.getParameters().indexOf(parameter));
    }
}
