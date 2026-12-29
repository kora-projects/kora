package io.koraframework.kora.app.annotation.processor.component;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.kora.app.annotation.processor.ProcessingContext;
import io.koraframework.kora.app.annotation.processor.declaration.ComponentDeclaration;

import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public sealed interface ComponentDependency {

    DependencyClaim claim();

    default CodeBlock write(ProcessingContext ctx, ClassName graphTypeName) {
        return switch (this) {
            case AllOfDependency allOf -> {
                var codeBlock = CodeBlock.builder();
                // explicit type arguments: javac infers a generic varargs call with many generic arguments in superlinear time
                switch (allOf.claim().claimType()) {
                    case ALL_OF_ONE -> codeBlock.add("$T.<$T>all(g", CommonClassNames.all, allOf.claim().type());
                    case ALL_OF_VALUE -> codeBlock.add("$T.<$T>allValues(g", CommonClassNames.all, allOf.claim().type());
                    case ALL_OF_PROMISE -> codeBlock.add("$T.<$T>allPromises(g", CommonClassNames.all, allOf.claim().type());
                    default -> throw new IllegalStateException("Kora internal error: unsupported All<T> claim type for code generation: " + allOf.claim());
                }
                var candidates = allOf.resolvedDependencies.stream().filter(d -> !d.component().declaration().isDefault()).toList();
                var override = candidates.size() == 1 ? candidates.getFirst() : null;
                var fallback = override == null || override.component().declaration().condition() == null ? null
                    : allOf.resolvedDependencies.stream()
                        .filter(d -> d.component().declaration().isDefault() && Objects.equals(d.component().tag(), override.component().tag()))
                        .findFirst().orElse(null);
                if (fallback != null && allOf.claim().claimType() == DependencyClaim.DependencyClaimType.ALL_OF_ONE
                    && allOf.resolvedDependencies.size() == 2) {
                    var prefix = codeBlock.build();
                    yield CodeBlock.of("($L ? $L, $L) : $L, $L, $L))", conditionMatches(override),
                        prefix, nodeWithMapper(override), prefix, nodeWithMapper(override), nodeWithMapper(fallback));
                }
                for (var dependency : allOf.resolvedDependencies) {
                    codeBlock.add(", $L", nodeWithMapper(dependency));
                }
                yield codeBlock.add(")").build();
            }
            case NullDependency(var claim) -> switch (claim.claimType()) {
                case ONE_NULLABLE -> CodeBlock.of("($T) null", claim.type());
                case NULLABLE_VALUE_OF -> CodeBlock.of("($T<$T>) null", CommonClassNames.valueOf, claim.type());
                case NULLABLE_PROMISE_OF -> CodeBlock.of("($T<$T>) null", CommonClassNames.promiseOf, claim.type());
                default -> throw new IllegalStateException("Kora internal error: unsupported nullable dependency claim type for code generation: " + claim);
            };
            case PromisedProxyParameterDependency promised -> {
                var dependency = Objects.requireNonNull(promised.realDependency);
                yield CodeBlock.of("g.promiseOf($T.$N.$N)", graphTypeName, dependency.holderName(), dependency.fieldName());
            }
            case PromiseOfDependency(var claim, var delegate) when delegate instanceof WrappedTargetDependency ->
                nullIfConditionFailed(claim, delegate.component(), graphTypeName, CodeBlock.of("g.promiseOf($T.$N.$N).map($T::value)", graphTypeName, delegate.component().holderName(), delegate.component().fieldName(), CommonClassNames.wrapped));
            case PromiseOfDependency(var claim, var delegate) ->
                nullIfConditionFailed(claim, delegate.component(), graphTypeName, CodeBlock.of("g.promiseOf($T.$N.$N)", graphTypeName, delegate.component().holderName(), delegate.component().fieldName()));
            case TargetDependency(var claim, var component) -> switch (claim.claimType()) {
                case ONE_REQUIRED -> CodeBlock.of("g.get($T.$N.$N)", graphTypeName, component.holderName(), component.fieldName());
                case ONE_NULLABLE -> CodeBlock.of("g.getNullable($T.$N.$N)", graphTypeName, component.holderName(), component.fieldName());
                case NODE_OF -> CodeBlock.of("$T.$N.$N", graphTypeName, component.holderName(), component.fieldName());
                default -> throw new IllegalStateException("Kora internal error: unsupported target dependency claim type for code generation: " + claim);
            };
            case TypeOfDependency(var claim) -> TypeOfDependency.buildTypeRef(ctx.types, claim.type());
            case ValueOfDependency(var claim, var delegate, _) when delegate instanceof WrappedTargetDependency ->
                nullIfConditionFailed(claim, delegate.component(), graphTypeName, CodeBlock.of("g.valueOf($T.$N.$N).map($T::value)", graphTypeName, delegate.component().holderName(), delegate.component().fieldName(), CommonClassNames.wrapped));
            case ValueOfDependency(var claim, var delegate, _) ->
                nullIfConditionFailed(claim, delegate.component(), graphTypeName, CodeBlock.of("g.valueOf($T.$N.$N)", graphTypeName, delegate.component().holderName(), delegate.component().fieldName()));
            case WrappedTargetDependency(var _, var component) -> CodeBlock.of("g.get($T.$N.$N).value()", graphTypeName, component.holderName(), component.fieldName());
            case OneOfDependency oneOfDependency -> {
                var dependencies = oneOfDependency.dependencies();
                var candidates = oneOfDependency.hasFallback() ? dependencies.subList(0, dependencies.size() - 1) : dependencies;
                var b = CodeBlock.builder();
                switch (oneOfDependency.claim().claimType()) {
                    case ONE_REQUIRED -> {
                        b.add("g.getOneOf(");
                    }
                    case VALUE_OF -> {
                        b.add("g.getOneValueOf(");
                    }
                    case PROMISE_OF -> {
                        b.add("g.getOnePromiseOf(");
                    }
                    default -> throw new IllegalStateException("Kora internal error: unsupported one-of dependency claim type for code generation: " + oneOfDependency.claim());
                }
                for (int i = 0; i < candidates.size(); i++) {
                    if (i > 0) b.add(", ");
                    b.add(nodeWithMapper(candidates.get(i)));
                }
                var selection = b.add(")").build();
                if (oneOfDependency.hasFallback()) {
                    var matches = candidates.stream().map(ComponentDependency::conditionMatches).collect(CodeBlock.joining(" || "));
                    yield CodeBlock.of("($L ? $L : $L)", matches, selection, dependencies.getLast().write(ctx, graphTypeName));
                }
                yield selection;
            }
            case GraphDependency _ -> CodeBlock.of("g");
        };
    }

    private static CodeBlock conditionMatches(SingleDependency dependency) {
        return CodeBlock.of("$L.condition().apply(g) instanceof $T.ConditionResult.Matched",
            dependency.component().nodeRef("_"), CommonClassNames.graphCondition);
    }

    private static CodeBlock nodeWithMapper(SingleDependency dependency) {
        var dependencyNode = dependency.component().nodeRef("some_fake_holder_idc");
        var wrapped = switch (dependency) {
            case WrappedTargetDependency _ -> true;
            case ValueOfDependency valueOf -> valueOf.delegate instanceof WrappedTargetDependency;
            case PromiseOfDependency promiseOf -> promiseOf.delegate instanceof WrappedTargetDependency;
            default -> false;
        };
        if (wrapped) {
            return CodeBlock.of("$T.<$T, $T>unwrap($L)", CommonClassNames.nodeWithMapper, dependency.claim().type(), dependency.component().type(), dependencyNode);
        }
        return CodeBlock.of("$T.<$T>node($L)", CommonClassNames.nodeWithMapper, dependency.claim().type(), dependencyNode);
    }

    /**
     * A nullable ValueOf/PromiseOf of a conditional component is null when the component condition failed, same as a nullable component itself
     */
    private static CodeBlock nullIfConditionFailed(DependencyClaim claim, ResolvedComponent component, ClassName graphTypeName, CodeBlock dependency) {
        if (!claim.claimType().isNullable() || component.declaration().condition() == null && component.parentConditions().isEmpty()) {
            return dependency;
        }
        return CodeBlock.of("($T.$N.$N.condition().apply(g) instanceof $T.ConditionResult.Failed ? null : $L)", graphTypeName, component.holderName(), component.fieldName(), CommonClassNames.graphCondition, dependency);
    }

    sealed interface SingleDependency extends ComponentDependency {
        ResolvedComponent component();
    }

    record TargetDependency(DependencyClaim claim, ResolvedComponent component) implements SingleDependency {
        @Override
        public String toString() {
            final StringBuilder sb = new StringBuilder("TargetDependency[");
            sb.append("claim=").append(claim);
            sb.append(", index=").append(component.index());
            sb.append(", fieldName=").append(component.fieldName());
            sb.append(", holder=").append(component.holderName());
            sb.append(", declaration=").append(component.declaration());
            if (component.templateParams() != null && !component.templateParams().isEmpty()) {
                sb.append(", templateParams=").append(component.templateParams());
            }
            sb.append(']');
            return sb.toString();
        }
    }

    record OneOfDependency(DependencyClaim claim, List<SingleDependency> dependencies, boolean hasFallback) implements ComponentDependency {}

    record WrappedTargetDependency(DependencyClaim claim, ResolvedComponent component) implements SingleDependency {

        @Override
        public String toString() {
            final StringBuilder sb = new StringBuilder("WrappedTargetDependency[");
            sb.append("claim=").append(claim);
            sb.append(", index=").append(component.index());
            sb.append(", fieldName=").append(component.fieldName());
            sb.append(", holder=").append(component.holderName());
            sb.append(", declaration=").append(component.declaration());
            if (component.templateParams() != null && !component.templateParams().isEmpty()) {
                sb.append(", templateParams=").append(component.templateParams());
            }
            sb.append(']');
            return sb.toString();
        }
    }

    record NullDependency(DependencyClaim claim) implements ComponentDependency {
    }

    record ValueOfDependency(DependencyClaim claim, SingleDependency delegate, boolean breaksCycle) implements SingleDependency {
        public ValueOfDependency(DependencyClaim claim, SingleDependency delegate) {
            this(claim, delegate, false);
        }

        @Override
        public ResolvedComponent component() {
            return delegate.component();
        }

        @Override
        public String toString() {
            final StringBuilder sb = new StringBuilder("ValueOfDependency[");
            sb.append("claim=").append(claim);

            ResolvedComponent resolvedComponent = component();
            sb.append(", index=").append(resolvedComponent.index());
            sb.append(", fieldName=").append(resolvedComponent.fieldName());
            sb.append(", holder=").append(resolvedComponent.holderName());
            sb.append(", declaration=").append(resolvedComponent.declaration());
            if (resolvedComponent.templateParams() != null && !resolvedComponent.templateParams().isEmpty()) {
                sb.append(", templateParams=").append(resolvedComponent.templateParams());
            }
            sb.append(']');
            return sb.toString();
        }
    }

    record PromiseOfDependency(DependencyClaim claim, SingleDependency delegate) implements SingleDependency {
        @Override
        public ResolvedComponent component() {
            return delegate.component();
        }

        @Override
        public String toString() {
            final StringBuilder sb = new StringBuilder("PromiseOfDependency[");
            sb.append("claim=").append(claim);

            ResolvedComponent resolvedComponent = component();
            sb.append(", index=").append(resolvedComponent.index());
            sb.append(", fieldName=").append(resolvedComponent.fieldName());
            sb.append(", holder=").append(resolvedComponent.holderName());
            sb.append(", declaration=").append(resolvedComponent.declaration());
            if (resolvedComponent.templateParams() != null && !resolvedComponent.templateParams().isEmpty()) {
                sb.append(", templateParams=").append(resolvedComponent.templateParams());
            }
            sb.append(']');
            return sb.toString();
        }
    }

    record TypeOfDependency(DependencyClaim claim) implements ComponentDependency {
        private static CodeBlock buildTypeRef(Types types, TypeMirror typeRef) {
            if (typeRef instanceof DeclaredType) {
                var b = CodeBlock.builder();
                var typeArguments = ((DeclaredType) typeRef).getTypeArguments();

                if (typeArguments.isEmpty()) {
                    b.add("$T.of($T.class)", CommonClassNames.typeRef, types.erasure(typeRef));
                } else {
                    b.add("$T.<$T>of($T.class", CommonClassNames.typeRef, typeRef, types.erasure(typeRef));
                    for (var typeArgument : typeArguments) {
                        b.add("$>,\n$L$<", buildTypeRef(types, typeArgument));
                    }
                    b.add("\n)");
                }
                return b.build();
            } else {
                return CodeBlock.of("$T.of($T.class)", CommonClassNames.typeRef, typeRef);
            }
        }
    }

    record GraphDependency(DependencyClaim claim) implements ComponentDependency {}


    final class AllOfDependency implements ComponentDependency {
        private final DependencyClaim claim;
        // AllOf dependencies has no resolved declaration: we will resolve them after graph building
        private final List<SingleDependency> resolvedDependencies = new ArrayList<>();

        public AllOfDependency(DependencyClaim claim) {this.claim = claim;}

        @Override
        public DependencyClaim claim() {return claim;}

        public void addResolved(List<SingleDependency> resolvedComponents) {
            this.resolvedDependencies.addAll(resolvedComponents);
        }

        public List<SingleDependency> getResolvedDependencies() {
            return Collections.unmodifiableList(resolvedDependencies);
        }

        @Override
        public String toString() {
            return "AllOfDependency[claim=" + claim + ']';
        }

    }

    final class PromisedProxyParameterDependency implements ComponentDependency {
        private final ComponentDeclaration declaration;
        private final DependencyClaim claim;
        ResolvedComponent realDependency;

        public PromisedProxyParameterDependency(ComponentDeclaration declaration, DependencyClaim claim) {
            this.declaration = declaration;
            this.claim = claim;
        }

        @Override
        public String toString() {
            return "PromisedProxyParameterDependency[claim=" + claim + ", declaration=" + declaration + ']';
        }

        public ComponentDeclaration declaration() {return declaration;}

        @Override
        public DependencyClaim claim() {return claim;}


        public ResolvedComponent promisedComponent() {
            return Objects.requireNonNull(this.realDependency);
        }

        public void setPromised(ResolvedComponent realDependency) {
            this.realDependency = realDependency;
        }
    }
}
