package io.koraframework.annotation.processor.common;

import com.palantir.javapoet.AnnotationSpec;

import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.lang.model.util.Elements;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class DeprecationUtils {
    private DeprecationUtils() {}

    public static final AnnotationSpec SUPPRESS_DEPRECATION = AnnotationSpec.builder(SuppressWarnings.class)
        .addMember("value", "$S", "deprecation")
        .build();

    public static boolean usesDeprecated(Elements elements, TypeElement type) {
        var visited = new HashSet<Element>();
        if (elementUsesDeprecated(elements, type, visited)) {
            return true;
        }
        if (typeUsesDeprecated(elements, type.getSuperclass(), visited)) {
            return true;
        }
        for (var superInterface : type.getInterfaces()) {
            if (typeUsesDeprecated(elements, superInterface, visited)) {
                return true;
            }
        }
        for (var member : elements.getAllMembers(type)) {
            if (member.getEnclosingElement() instanceof TypeElement owner && owner.getQualifiedName().contentEquals("java.lang.Object")) {
                continue;
            }
            if (elementUsesDeprecated(elements, member, visited)) {
                return true;
            }
        }
        return false;
    }

    public static boolean usesDeprecated(Elements elements, TypeMirror type) {
        return typeUsesDeprecated(elements, type, new HashSet<>());
    }

    public static boolean isDeprecated(Elements elements, Element element) {
        for (var e = element; e != null && e.getKind() != ElementKind.PACKAGE && e.getKind() != ElementKind.MODULE; e = e.getEnclosingElement()) {
            if (elements.isDeprecated(e)) {
                return true;
            }
        }
        return false;
    }

    private static boolean elementUsesDeprecated(Elements elements, Element element, Set<Element> visited) {
        if (isDeprecated(elements, element)) {
            return true;
        }
        for (var annotation : element.getAnnotationMirrors()) {
            if (annotationUsesDeprecated(elements, annotation, visited)) {
                return true;
            }
        }
        if (element instanceof ExecutableElement method) {
            if (typeUsesDeprecated(elements, method.getReturnType(), visited)) {
                return true;
            }
            for (var parameter : method.getParameters()) {
                if (elementUsesDeprecated(elements, parameter, visited)) {
                    return true;
                }
            }
            for (var thrownType : method.getThrownTypes()) {
                if (typeUsesDeprecated(elements, thrownType, visited)) {
                    return true;
                }
            }
            return false;
        }
        if (element instanceof VariableElement) {
            return typeUsesDeprecated(elements, element.asType(), visited);
        }
        return false;
    }

    private static boolean annotationUsesDeprecated(Elements elements, AnnotationMirror annotation, Set<Element> visited) {
        if (typeUsesDeprecated(elements, annotation.getAnnotationType(), visited)) {
            return true;
        }
        for (var value : annotation.getElementValues().values()) {
            if (annotationValueUsesDeprecated(elements, value.getValue(), visited)) {
                return true;
            }
        }
        return false;
    }

    private static boolean annotationValueUsesDeprecated(Elements elements, Object value, Set<Element> visited) {
        return switch (value) {
            case TypeMirror type -> typeUsesDeprecated(elements, type, visited);
            case AnnotationMirror annotation -> annotationUsesDeprecated(elements, annotation, visited);
            case List<?> values -> values.stream().anyMatch(v -> annotationValueUsesDeprecated(elements, ((AnnotationValue) v).getValue(), visited));
            default -> false;
        };
    }

    private static boolean typeUsesDeprecated(Elements elements, TypeMirror type, Set<Element> visited) {
        return switch (type) {
            case DeclaredType declaredType -> isDeprecated(elements, declaredType.asElement())
                || declaredType.getTypeArguments().stream().anyMatch(t -> typeUsesDeprecated(elements, t, visited));
            case ArrayType arrayType -> typeUsesDeprecated(elements, arrayType.getComponentType(), visited);
            case WildcardType wildcardType -> wildcardType.getExtendsBound() != null && typeUsesDeprecated(elements, wildcardType.getExtendsBound(), visited)
                || wildcardType.getSuperBound() != null && typeUsesDeprecated(elements, wildcardType.getSuperBound(), visited);
            case TypeVariable typeVariable -> visited.add(typeVariable.asElement())
                && (typeUsesDeprecated(elements, typeVariable.getUpperBound(), visited) || typeUsesDeprecated(elements, typeVariable.getLowerBound(), visited));
            case IntersectionType intersectionType -> intersectionType.getBounds().stream().anyMatch(t -> typeUsesDeprecated(elements, t, visited));
            default -> false;
        };
    }
}
