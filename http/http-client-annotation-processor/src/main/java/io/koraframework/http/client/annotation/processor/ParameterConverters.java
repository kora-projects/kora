package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.CommonUtils;

import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.*;

final class ParameterConverters {

    private static final Set<String> TYPES_WITHOUT_CONVERTER = Set.of("java.lang.String", "java.lang.Integer", "java.lang.Long", "java.lang.Boolean");

    private ParameterConverters() {}

    static Map<String, ParameterizedTypeName> parse(List<MethodData> methods) {
        var result = new HashMap<String, ParameterizedTypeName>();
        for (var method : methods) {
            for (var parameter : method.parameters()) {
                if (parameter instanceof Parameter.PathParameter pathParameter) {
                    var type = method.parameterType(pathParameter.parameter());
                    if (requiresConverter(type)) {
                        result.put(converterName(method, pathParameter.parameter()), converterTypeName(type));
                    }
                }
                if (parameter instanceof Parameter.QueryParameter queryParameter) {
                    var type = method.parameterType(queryParameter.parameter());
                    if (CommonUtils.isMap(type)) {
                        type = ((DeclaredType) type).getTypeArguments().get(1);
                    }
                    if (CommonUtils.isCollection(type)) {
                        type = ((DeclaredType) type).getTypeArguments().get(0);
                    }

                    if (requiresConverter(type)) {
                        result.put(converterName(method, queryParameter.parameter()), converterTypeName(type));
                    }
                }
                if (parameter instanceof Parameter.HeaderParameter headerParameter) {
                    addConverter(result, method, headerParameter.parameter(), httpHeaders);
                }
                if (parameter instanceof Parameter.CookieParameter cookieParameter) {
                    addConverter(result, method, cookieParameter.parameter(), httpCookie);
                }
            }
        }
        return result;
    }

    private static void addConverter(Map<String, ParameterizedTypeName> result, MethodData method, VariableElement parameter, ClassName typeWithoutConverter) {
        var parameterType = method.parameterType(parameter);
        var type = parameterType;
        if (CommonUtils.isCollection(type)) {
            type = ((DeclaredType) type).getTypeArguments().get(0);
        } else if (CommonUtils.isMap(type)) {
            type = ((DeclaredType) type).getTypeArguments().get(1);
        }

        if (requiresConverter(type) && !ClassName.get(parameterType).equals(typeWithoutConverter)) {
            result.put(converterName(method, parameter), converterTypeName(type));
        }
    }

    static boolean requiresConverter(TypeMirror type) {
        if (type.getKind().isPrimitive()) {
            return false;
        }
        if (type instanceof DeclaredType dt) {
            return !TYPES_WITHOUT_CONVERTER.contains(dt.asElement().toString());
        }
        return false;
    }

    static String converterName(MethodData method, VariableElement parameter) {
        return method.element().getSimpleName().toString() + "_" + method.element().getParameters().indexOf(parameter) + "Converter";
    }

    private static ParameterizedTypeName converterTypeName(TypeMirror type) {
        return ParameterizedTypeName.get(stringParameterConverter, TypeName.get(type));
    }
}
