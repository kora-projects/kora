package io.koraframework.openapi.generator.common;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

public final class TypeNames {

    private TypeNames() {}

    public static String simpleName(TypeName type) {
        if (type instanceof ClassName className) {
            return String.join("", className.simpleNames());
        }
        if (type instanceof ParameterizedTypeName parameterized) {
            var name = new StringBuilder(simpleName(parameterized.rawType()));
            for (var typeArgument : parameterized.typeArguments()) {
                name.append(simpleName(typeArgument));
            }
            return name.toString();
        }
        if (type instanceof ArrayTypeName array) {
            return simpleName(array.componentType().box()) + "Array";
        }
        return type.withoutAnnotations().toString().replaceAll("\\W", "");
    }
}
