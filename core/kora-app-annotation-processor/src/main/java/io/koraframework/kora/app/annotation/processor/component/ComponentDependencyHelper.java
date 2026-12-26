package io.koraframework.kora.app.annotation.processor.component;

import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.*;
import io.koraframework.kora.app.annotation.processor.ProcessingContext;
import io.koraframework.kora.app.annotation.processor.component.DependencyClaim.DependencyClaimType;
import io.koraframework.kora.app.annotation.processor.declaration.ComponentDeclaration;
import io.koraframework.kora.app.annotation.processor.declaration.ModuleDeclaration;
import io.koraframework.kora.app.annotation.processor.exception.DependencySourceFormatter;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import java.util.ArrayList;
import java.util.List;

public class ComponentDependencyHelper {

    public static List<DependencyClaim> parseDependencyClaims(ProcessingContext ctx, ComponentDeclaration componentDeclaration) {
        switch (componentDeclaration) {
            case ComponentDeclaration.FromModuleComponent moduleComponent -> {
                var element = moduleComponent.method();
                var result = new ArrayList<DependencyClaim>(moduleComponent.methodParameterTypes().size() + 1);
                if (moduleComponent.module() instanceof ModuleDeclaration.ClassModule(var moduleTypeElement)) {
                    result.add(new DependencyClaim(element, moduleTypeElement.asType(), null, DependencyClaimType.ONE_REQUIRED));
                } else if (moduleComponent.module() instanceof ModuleDeclaration.FactoryModule(var moduleTypeElement, var moduleTag)) {
                    result.add(new DependencyClaim(element, moduleTypeElement.asType(), moduleTag, DependencyClaimType.ONE_REQUIRED));
                }
                for (int i = 0; i < moduleComponent.methodParameterTypes().size(); i++) {
                    var parameterType = moduleComponent.methodParameterTypes().get(i);
                    var parameterElement = element.getParameters().get(i);
                    var tag = TagUtils.parseTagValue(parameterElement);
                    if (CommonClassNames.tagFactory.canonicalName().equals(tag)) {
                        if (moduleComponent.module() instanceof ModuleDeclaration.FactoryModule(_, var moduleTag)) {
                            tag = moduleTag;
                        }
                    }
                    var isNullable = CommonUtils.isNullable(parameterElement);
                    result.add(parseClaim(parameterElement, parameterType, tag, isNullable));
                }
                return result;
            }
            case ComponentDeclaration.AnnotatedComponent annotated -> {
                var element = annotated.constructor();
                var result = new ArrayList<DependencyClaim>(element.getParameters().size());
                for (int i = 0; i < annotated.methodParameterTypes().size(); i++) {
                    var parameterType = annotated.methodParameterTypes().get(i);
                    var parameterElement = element.getParameters().get(i);
                    var tags = TagUtils.parseTagValue(parameterElement);
                    var isNullable = CommonUtils.isNullable(parameterElement);
                    result.add(parseClaim(parameterElement, parameterType, tags, isNullable));
                }
                return result;
            }
            case ComponentDeclaration.FromExtensionComponent fromExtension -> {
                var result = new ArrayList<DependencyClaim>(fromExtension.dependencyTypes().size() + 1);
                var executable = fromExtension.source().getKind() == ElementKind.METHOD || fromExtension.source().getKind() == ElementKind.CONSTRUCTOR
                    ? (ExecutableElement) fromExtension.source()
                    : null;
                for (int i = 0; i < fromExtension.dependencyTypes().size(); i++) {
                    var parameterType = fromExtension.dependencyTypes().get(i);
                    var tags = fromExtension.dependencyTags().get(i);
                    var element = executable == null ? fromExtension.source() : executable.getParameters().get(i);
                    var isNullable = element != null && CommonUtils.isNullable(element);
                    result.add(parseClaim(element, parameterType, tags, isNullable));
                }
                return result;
            }
            case ComponentDeclaration.OptionalComponent _, ComponentDeclaration.PromisedProxyComponent _ ->
                throw new IllegalStateException("Kora internal error: synthetic component cannot declare dependencies: " + componentDeclaration);
        }
    }

    public static DependencyClaim parseClaim(Element sourceElement, TypeMirror parameterType, @Nullable String tag, boolean isNullable) {
        if (TypeParameterUtils.hasRawTypes(parameterType)) {
            throw new ProcessingErrorException("""
                Dependency uses a raw type:
                  type: %s%s

                Raw types are forbidden because they make dependency resolution ambiguous.

                Fix:
                  - Specify generic type arguments explicitly.
                  - Replace raw collections/providers with parameterized types.
                """.formatted(DependencySourceFormatter.type(parameterType), DependencySourceFormatter.locationSection(sourceElement)).stripTrailing(), sourceElement);
        }

        var typeName = TypeName.get(parameterType);
        if (typeName.equals(CommonClassNames.graph) || typeName.equals(CommonClassNames.refreshableGraph)) {
            return new DependencyClaim(sourceElement, parameterType, tag, DependencyClaimType.GRAPH);
        }
        if (typeName instanceof ParameterizedTypeName ptn && parameterType instanceof DeclaredType dt) {
            if (ptn.rawType().canonicalName().equals(CommonClassNames.typeRef.canonicalName())) {
                var type = dt.getTypeArguments().getFirst();
                if (type instanceof ArrayType array && !isGenericArray(array)) {
                    return new DependencyClaim(type, tag, DependencyClaimType.TYPE_REF, sourceElement);
                }
                return new DependencyClaim(sourceElement, type, tag, DependencyClaimType.TYPE_REF);
            }
            if (ptn.rawType().canonicalName().equals(CommonClassNames.node.canonicalName())) {
                var type = dt.getTypeArguments().getFirst();
                if (type.getKind() == TypeKind.DECLARED) {
                    return new DependencyClaim(sourceElement, type, tag, DependencyClaimType.NODE_OF);
                }
                if (type.getKind() == TypeKind.WILDCARD && type instanceof WildcardType wildcard) {
                    if (wildcard.getExtendsBound() != null) {
                        return new DependencyClaim(sourceElement, wildcard.getExtendsBound(), tag, DependencyClaimType.NODE_OF);
                    }
                }
                throw new ProcessingErrorException("""
                    Invalid Node dependency argument:
                      expected: Node<T> or Node<? extends T>
                      found:    %s%s

                    Fix:
                      - Use a concrete reference type as Node<T>.
                      - Avoid wildcards without an extends bound.
                    """.formatted(DependencySourceFormatter.type(parameterType), DependencySourceFormatter.locationSection(sourceElement)).stripTrailing(), sourceElement);
            }
            if (ptn.rawType().canonicalName().equals(CommonClassNames.all.canonicalName())) {
                if (ptn.typeArguments().getFirst() instanceof ParameterizedTypeName allOfType && dt.getTypeArguments().getFirst() instanceof DeclaredType allOfTypeName) {
                    if (allOfType.rawType().canonicalName().equals(CommonClassNames.valueOf.canonicalName())) {
                        return new DependencyClaim(sourceElement, allOfTypeName.getTypeArguments().getFirst(), tag, DependencyClaimType.ALL_OF_VALUE);
                    }
                    if (allOfType.rawType().canonicalName().equals(CommonClassNames.promiseOf.canonicalName())) {
                        return new DependencyClaim(sourceElement, allOfTypeName.getTypeArguments().getFirst(), tag, DependencyClaimType.ALL_OF_PROMISE);
                    }
                }
                return new DependencyClaim(sourceElement, dt.getTypeArguments().getFirst(), tag, DependencyClaimType.ALL_OF_ONE);
            }
            if (ptn.rawType().canonicalName().equals(CommonClassNames.valueOf.canonicalName())) {
                if (isNullable) {
                    return new DependencyClaim(sourceElement, dt.getTypeArguments().getFirst(), tag, DependencyClaimType.NULLABLE_VALUE_OF);
                } else {
                    return new DependencyClaim(sourceElement, dt.getTypeArguments().getFirst(), tag, DependencyClaimType.VALUE_OF);
                }
            }
            if (ptn.rawType().canonicalName().equals(CommonClassNames.promiseOf.canonicalName())) {
                if (isNullable) {
                    return new DependencyClaim(sourceElement, dt.getTypeArguments().getFirst(), tag, DependencyClaimType.NULLABLE_PROMISE_OF);
                } else {
                    return new DependencyClaim(sourceElement, dt.getTypeArguments().getFirst(), tag, DependencyClaimType.PROMISE_OF);
                }
            }
        }
        if (isNullable) {
            return new DependencyClaim(sourceElement, parameterType, tag, DependencyClaimType.ONE_NULLABLE);
        } else {
            return new DependencyClaim(sourceElement, parameterType, tag, DependencyClaimType.ONE_REQUIRED);
        }
    }

    private static boolean isGenericArray(ArrayType array) {
        return switch (array.getComponentType()) {
            case ArrayType component -> isGenericArray(component);
            case DeclaredType component -> !component.getTypeArguments().isEmpty();
            default -> false;
        };
    }

}
