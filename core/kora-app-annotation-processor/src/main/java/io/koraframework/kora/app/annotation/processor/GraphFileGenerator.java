package io.koraframework.kora.app.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.annotation.processor.common.NameUtils;
import io.koraframework.kora.app.annotation.processor.component.ComponentDependency;
import io.koraframework.kora.app.annotation.processor.component.DependencyClaim;
import io.koraframework.kora.app.annotation.processor.component.ResolvedComponent;
import io.koraframework.kora.app.annotation.processor.declaration.ComponentDeclaration;
import io.koraframework.kora.app.annotation.processor.declaration.ModuleDeclaration;
import io.koraframework.kora.app.annotation.processor.interceptor.ComponentInterceptors;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;
import java.util.function.Supplier;

public class GraphFileGenerator {
    private final ProcessingContext ctx;
    private final Element classElement;
    private final List<TypeElement> allModules;
    private final ComponentInterceptors interceptors;
    private final List<ResolvedComponent> components;
    private final Map<ClassName, ResolvedComponent> conditions;

    public GraphFileGenerator(ProcessingContext ctx, Element classElement, List<TypeElement> allModules, ComponentInterceptors interceptors, List<ResolvedComponent> components, Map<ClassName, ResolvedComponent> conditions) {
        this.ctx = ctx;
        this.classElement = classElement;
        this.allModules = allModules;
        this.interceptors = interceptors;
        this.components = components;
        this.conditions = conditions;
    }

    public JavaFile generate() {
        var packageElement = (PackageElement) classElement.getEnclosingElement();
        var implClass = ClassName.get(packageElement.getQualifiedName().toString(), "$" + classElement.getSimpleName().toString() + "Impl");
        var graphName = classElement.getSimpleName().toString() + "Graph";
        var graphTypeName = ClassName.get(packageElement.getQualifiedName().toString(), graphName);
        var classBuilder = TypeSpec.classBuilder(graphName)
            .addAnnotation(AnnotationUtils.generated(KoraAppProcessor.class))
            .addModifiers(Modifier.PUBLIC)
            .addSuperinterface(ParameterizedTypeName.get(ClassName.get(Supplier.class), CommonClassNames.applicationGraphDraw))
            .addField(CommonClassNames.applicationGraphDraw, "graphDraw", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .addMethod(MethodSpec
                .methodBuilder("get")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(CommonClassNames.applicationGraphDraw)
                .addStatement("return graphDraw")
                .build());
        var currentClass = (TypeSpec.Builder) null;
        var currentConstructor = (MethodSpec.Builder) null;
        int holders = 0;
        var componentsList = new ArrayList<>(components);
        for (int i = 0; i < componentsList.size(); i++) {
            var componentNumber = i % KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS;
            if (componentNumber == 0) {
                if (currentClass != null) {
                    currentClass.addMethod(currentConstructor.build());
                    classBuilder.addType(currentClass.build());
                    var prevNumber = ((i / KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS) - 1);
                    classBuilder.addField(graphTypeName.nestedClass("ComponentHolder" + prevNumber), "holder" + prevNumber, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL);
                }
                holders++;
                var className = graphTypeName.nestedClass("ComponentHolder" + i / KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS);
                currentClass = TypeSpec.classBuilder(className)
                    .addAnnotation(AnnotationUtils.generated(KoraAppProcessor.class))
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL);
                currentConstructor = MethodSpec.constructorBuilder()
                    .addModifiers(Modifier.PUBLIC)
                    .addParameter(CommonClassNames.applicationGraphDraw, "graphDraw")
                    .addParameter(implClass, "impl")
                    .addStatement("var map = new $T<$T, $T>()", HashMap.class, String.class, Type.class)
                    .beginControlFlow("for (var field : $T.class.getDeclaredFields())", className)
                    .addStatement("if (!field.getName().startsWith($S)) continue", "component")
                    .addStatement("map.put(field.getName(), (($T) field.getGenericType()).getActualTypeArguments()[0])", ParameterizedType.class)
                    .endControlFlow();
                for (int j = 0; j < i / KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS; j++) {
                    currentConstructor.addParameter(graphTypeName.nestedClass("ComponentHolder" + j), "ComponentHolder" + j);
                }
            }
            var component = componentsList.get(i);
            TypeName componentTypeName = TypeName.get(component.type()).box();
            var typeMirrorElement = ctx.types.asElement(component.type());
            if (typeMirrorElement instanceof TypeElement te) {
                var annotation = AnnotationUtils.findAnnotation(typeMirrorElement, CommonClassNames.aopProxy);
                if (annotation != null) {
                    var superElement = ctx.types.asElement(te.getSuperclass());
                    var aopProxyName = NameUtils.generatedType(superElement, "_AopProxy");
                    if (typeMirrorElement.getSimpleName().contentEquals(aopProxyName)) {
                        componentTypeName = TypeName.get(te.getSuperclass()).box();
                    }
                }
            }

            currentClass.addField(FieldSpec.builder(ParameterizedTypeName.get(CommonClassNames.node, componentTypeName), component.fieldName(), Modifier.PRIVATE, Modifier.FINAL).build());
            currentConstructor.addStatement("var _type_of_$L = map.get($S)", component.fieldName(), component.fieldName());
            var statement = this.generateComponentStatement(graphTypeName, component);
            currentConstructor.addStatement(statement);
        }
        if (components.size() > 0) {
            var lastComponentNumber = components.size() / KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS;
            if (components.size() % KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS == 0) {
                lastComponentNumber--;
            }
            currentClass.addMethod(currentConstructor.build());
            classBuilder.addType(currentClass.build());
            classBuilder.addField(graphTypeName.nestedClass("ComponentHolder" + lastComponentNumber), "holder" + lastComponentNumber, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL);
        }


        var staticBlock = CodeBlock.builder();

        staticBlock
            .addStatement("var impl = new $T()", implClass)
            .addStatement("graphDraw = new $T($T.class)", CommonClassNames.applicationGraphDraw, classElement);
        for (int i = 0; i < holders; i++) {
            staticBlock.add("$N = new $T(graphDraw, impl", "holder" + i, graphTypeName.nestedClass("ComponentHolder" + i));
            for (int j = 0; j < i; j++) {
                staticBlock.add(", holder" + j);
            }
            staticBlock.add(");\n");
        }

        for (var component : components) {
            if (component.conditionalRootOverride != null) {
                staticBlock.addStatement("graphDraw.addExclusiveRootPair($L, $L)",
                    component.nodeRef("_"), component.conditionalRootOverride.nodeRef("_"));
            }
        }

        var selectionGroups = new ArrayList<Set<ResolvedComponent>>();
        for (var component : components) {
            for (var dependency : component.dependencies()) {
                if (dependency instanceof ComponentDependency.OneOfDependency selection
                    && selection.claim().claimType() == DependencyClaim.DependencyClaimType.ONE_REQUIRED
                    && selection.dependencies().size() > 1) {
                    var members = selection.dependencies().stream().map(ComponentDependency.SingleDependency::component).toList();
                    var group = Set.copyOf(members);
                    if (selectionGroups.stream().anyMatch(existing -> !existing.equals(group) && !Collections.disjoint(existing, group))) {
                        throw new ProcessingErrorException("Overlapping required conditional candidate sets for " + selection.claim(), component.declaration().source());
                    }
                    selectionGroups.add(group);
                    var prerequisites = new LinkedHashSet<>(members);
                    prerequisites.add(component);

                    var candidates = members.stream().map(candidate -> candidate.nodeRef("_")).collect(CodeBlock.joining(", "));
                    var requirements = CodeBlock.builder().add("$T.ofEntries(", Map.class);
                    var separator = "";
                    for (var member : members) {
                        var consumers = components.stream()
                            .filter(consumer -> consumer.dependencies().stream().anyMatch(dep ->
                                dep instanceof ComponentDependency.SingleDependency single
                                    && single.claim().claimType() == DependencyClaim.DependencyClaimType.ONE_REQUIRED
                                    && single.component() == member))
                            .toList();
                        prerequisites.addAll(consumers);
                        if (!consumers.isEmpty()) {
                            requirements.add("$L$T.entry($L, $T.of($L))", separator, Map.class, member.nodeRef("_"),
                                List.class, consumers.stream().map(consumer -> consumer.nodeRef("_")).collect(CodeBlock.joining(", ")));
                            separator = ", ";
                        }
                    }
                    validateSelectionConditions(group, prerequisites, component);
                    staticBlock.addStatement("graphDraw.addRequiredSelection($T.of($L), $L, $L, $L)",
                        List.class, candidates, selection.hasFallback(), component.nodeRef("_"), requirements.add(")").build());
                }
            }
        }

        if (!selectionGroups.isEmpty() || components.stream().anyMatch(component -> component.conditionalRootOverride != null)) {
            var roots = components.stream().filter(ResolvedComponent::isRoot)
                .map(component -> component.nodeRef("_")).collect(CodeBlock.joining(", "));
            var conditionNodes = components.stream().filter(conditions::containsValue)
                .map(component -> component.nodeRef("_")).collect(CodeBlock.joining(", "));
            staticBlock.addStatement("graphDraw.setActivationRoots($T.of($L), $T.of($L))", List.class, roots, List.class, conditionNodes);
            for (var component : components) {
                var activationDependencies = new LinkedHashSet<ResolvedComponent>();
                for (var dependency : component.dependencies()) {
                    switch (dependency) {
                        case ComponentDependency.NullDependency _ -> {}
                        case ComponentDependency.SingleDependency single -> activationDependencies.add(single.component());
                        case ComponentDependency.PromisedProxyParameterDependency proxy -> activationDependencies.add(proxy.promisedComponent());
                        case ComponentDependency.AllOfDependency all ->
                            all.getResolvedDependencies().forEach(item -> activationDependencies.add(item.component()));
                        case ComponentDependency.OneOfDependency one ->
                            one.dependencies().forEach(item -> activationDependencies.add(item.component()));
                        default -> {}
                    }
                }
                if (!activationDependencies.isEmpty()) {
                    staticBlock.addStatement("graphDraw.addActivationDependencies($L, $T.of($L))", component.nodeRef("_"), List.class,
                        activationDependencies.stream().map(dependency -> dependency.nodeRef("_")).collect(CodeBlock.joining(", ")));
                }
            }
        }

        var supplierMethodBuilder = MethodSpec.methodBuilder("graph")
            .returns(CommonClassNames.applicationGraphDraw)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addStatement("return graphDraw");


        return JavaFile.builder(packageElement.getQualifiedName().toString(), classBuilder
                .addMethod(supplierMethodBuilder.build())
                .addStaticBlock(staticBlock.build())
                .build())
            .build();
    }

    private CodeBlock parentCondition(ResolvedComponent component) {
        if (component.parentConditions().size() == 1) {
            var conditionComponent = Objects.requireNonNull(conditions.get(component.parentConditions().iterator().next()));
            return CodeBlock.of("g.condition($L)", conditionComponent.nodeRef("_"));
        } else {
            var b = CodeBlock.builder();
            b.add("$T.or(", CommonClassNames.graphCondition);
            var parentConditions = new ArrayList<>(component.parentConditions());
            for (int i = 0; i < parentConditions.size(); i++) {
                if (i > 0) {
                    b.add(", ");
                }
                var condition = parentConditions.get(i);
                var conditionComponent = Objects.requireNonNull(conditions.get(condition));
                b.add("g.condition($L)", conditionComponent.nodeRef("_"));
            }
            b.add(")");
            return b.build();
        }
    }

    private void validateSelectionConditions(Set<ResolvedComponent> members, Set<ResolvedComponent> prerequisites, ResolvedComponent consumer) {
        var pending = new ArrayDeque<ResolvedComponent>();
        var visited = new HashSet<ResolvedComponent>();
        for (var prerequisite : prerequisites) {
            addConditionDependencies(prerequisite, pending);
        }
        while (!pending.isEmpty()) {
            var component = pending.removeFirst();
            if (members.contains(component)) {
                throw new ProcessingErrorException("Circular conditional selection: a condition for " + consumer.declaration().declarationString()
                    + " depends on candidate " + component.declaration().declarationString(), consumer.declaration().source());
            }
            if (!visited.add(component)) {
                continue;
            }
            addConditionDependencies(component, pending);
            for (var dependency : component.dependencies()) {
                switch (dependency) {
                    case ComponentDependency.TargetDependency target when target.claim().claimType() != DependencyClaim.DependencyClaimType.NODE_OF ->
                        pending.add(target.component());
                    case ComponentDependency.WrappedTargetDependency target -> pending.add(target.component());
                    case ComponentDependency.AllOfDependency all when all.claim().claimType() == DependencyClaim.DependencyClaimType.ALL_OF_ONE ->
                        all.getResolvedDependencies().forEach(item -> pending.add(item.component()));
                    case ComponentDependency.OneOfDependency one when one.claim().claimType() == DependencyClaim.DependencyClaimType.ONE_REQUIRED ->
                        one.dependencies().forEach(item -> pending.add(item.component()));
                    default -> {}
                }
            }
        }
    }

    private void addConditionDependencies(ResolvedComponent component, Deque<ResolvedComponent> pending) {
        if (component.declaration().condition() != null) {
            pending.add(Objects.requireNonNull(conditions.get(component.declaration().condition())));
        }
        if (component.conditionalRootOverride != null) {
            pending.add(Objects.requireNonNull(conditions.get(component.conditionalRootOverride.declaration().condition())));
        }
        component.parentConditions().forEach(tag -> pending.add(Objects.requireNonNull(conditions.get(tag))));
    }

    private CodeBlock generateComponentStatement(ClassName graphTypeName, ResolvedComponent component) {
        var statement = CodeBlock.builder();
        var declaration = component.declaration();
        var componentHolder = component.holderName();
        var componentField = component.fieldName();
        statement.add("$L = graphDraw.addNode(_type_of_$L, ", componentField, componentField);
        if (component.tag() == null) {
            statement.add("null, \n");
        } else {
            statement.add("$L.class, \n", component.tag());
        }

        var ownCondition = component.declaration().condition();
        var condition = CodeBlock.builder();
        if (component.conditionalRootOverride != null) {
            var overrideCondition = Objects.requireNonNull(conditions.get(component.conditionalRootOverride.declaration().condition()));
            condition.add("g.condition($L).eval() instanceof $T.ConditionResult.Matched"
                + " ? $T.ConditionResult.failed($S) : ", overrideCondition.nodeRef("_"), CommonClassNames.graphCondition,
                CommonClassNames.graphCondition, "The conditional root override is active");
        }
        if (component.parentConditions().isEmpty() && ownCondition == null) {
            if (condition.isEmpty()) {
                statement.add("null,\n");
            } else {
                condition.add("$T.ConditionResult.matched($S)", CommonClassNames.graphCondition, "The conditional root override is inactive");
                statement.add("g -> $L,\n", condition.build());
            }
        } else {
            if (component.parentConditions().isEmpty()) {
                condition.add("g.condition($L).eval()", Objects.requireNonNull(conditions.get(ownCondition)).nodeRef("_"));
            } else if (ownCondition == null) {
                condition.add("$L.eval()", parentCondition(component));
            } else {
                condition.add("$T.and($L, g.condition($L)).eval()", CommonClassNames.graphCondition,
                    parentCondition(component), Objects.requireNonNull(conditions.get(ownCondition)).nodeRef("_"));
            }
            statement.add("g -> $L,\n", condition.build());
        }

        var createDependencies = this.getCreateDependencies(componentHolder, component);
        statement.add("$L,\n", createDependencies);

        var refreshDependencies = this.getRefreshDependencies(componentHolder, component);
        statement.add("$L,\n", refreshDependencies);

        var interceptorsFor = interceptors.interceptorsFor(component);
        statement.add("$T.of(", List.class);
        for (int i = 0; i < interceptorsFor.size(); i++) {
            if (i > 0) {
                statement.add(", ");
            }
            var interceptor = interceptorsFor.get(i);
            statement.add("$L", interceptor.component().nodeRef(componentHolder));
        }
        statement.add("),\n");

        statement.add("g -> ");
        var dependenciesCode = this.generateDependenciesCode(ctx, component, graphTypeName, 0);

        switch (declaration) {
            case ComponentDeclaration.AnnotatedComponent annotatedComponent -> {
                statement.add("new $T", ClassName.get(annotatedComponent.typeElement()));
                if (!annotatedComponent.typeVariables().isEmpty()) {
                    statement.add("<");
                    for (int i = 0; i < annotatedComponent.typeVariables().size(); i++) {
                        if (i > 0) statement.add(", ");
                        statement.add("$T", annotatedComponent.typeVariables().get(i));
                    }
                    statement.add(">");
                }
                statement.add("($L)", dependenciesCode);
            }
            case ComponentDeclaration.FromModuleComponent moduleComponent -> {
                if (moduleComponent.module() instanceof ModuleDeclaration.ClassModule || moduleComponent.module() instanceof ModuleDeclaration.FactoryModule) {
                    dependenciesCode = this.generateDependenciesCode(ctx, component, graphTypeName, 1);
                    var moduleInstDep = component.dependencies().getFirst();
                    statement.add("$L.", moduleInstDep.write(ctx, graphTypeName));
                } else {
                    if (moduleComponent.module() instanceof ModuleDeclaration.AnnotatedModule(var element)) {
                        statement.add("impl.module$L.", allModules.indexOf(element));
                    } else {
                        statement.add("impl.");
                    }
                }
                if (!moduleComponent.typeVariables().isEmpty()) {
                    statement.add("<");
                    for (int i = 0; i < moduleComponent.typeVariables().size(); i++) {
                        if (i > 0) statement.add(", ");
                        statement.add("$T", moduleComponent.typeVariables().get(i));
                    }
                    statement.add(">");
                }
                statement.add("$L($L)", moduleComponent.method().getSimpleName(), dependenciesCode);
            }
            case ComponentDeclaration.FromExtensionComponent extension -> statement.add(extension.generator().apply(dependenciesCode));
            case ComponentDeclaration.PromisedProxyComponent promisedProxyComponent -> {
                if (promisedProxyComponent.typeElement().getTypeParameters().isEmpty()) {
                    statement.add("new $T($L)", promisedProxyComponent.className(), dependenciesCode);
                } else {
                    statement.add("new $T<>($L)", promisedProxyComponent.className(), dependenciesCode);
                }
            }
            case ComponentDeclaration.OptionalComponent optional -> {
                var optionalOf = ((DeclaredType) optional.type()).getTypeArguments().get(0);
                statement.add("$T.<$T>ofNullable($L)", Optional.class, optionalOf, dependenciesCode);
            }
            case null, default -> throw new IllegalStateException("Kora internal error: graph generator got unsupported component declaration: " + declaration);
        }
        statement.add(")");
        return statement.build();

    }


    private CodeBlock generateDependenciesCode(ProcessingContext ctx, ResolvedComponent component, ClassName graphTypeName, int startFrom) {
        var resolvedDependencies = component.dependencies();
        if (resolvedDependencies.isEmpty()) {
            return CodeBlock.of("");
        }
        var b = CodeBlock.builder();
        b.indent();
        b.add("\n");
        for (int i = startFrom, dependenciesSize = resolvedDependencies.size(); i < dependenciesSize; i++) {
            if (i > startFrom) b.add(",\n");
            var resolvedDependency = resolvedDependencies.get(i);
            b.add(resolvedDependency.write(ctx, graphTypeName));
        }
        b.unindent();
        b.add("\n");
        return b.build();
    }

    private CodeBlock getCreateDependencies(String componentHolder, ResolvedComponent component) {
        var result = new ArrayList<ResolvedComponent>();
        if (component.conditionalRootOverride != null) {
            result.add(Objects.requireNonNull(conditions.get(component.conditionalRootOverride.declaration().condition())));
        }
        if (component.declaration().condition() != null) {
            var condition = Objects.requireNonNull(this.conditions.get(component.declaration().condition()));
            result.add(condition);
        }
        for (var parentConditionTag : component.parentConditions()) {
            var condition = Objects.requireNonNull(this.conditions.get(parentConditionTag));
            result.add(condition);
        }
        for (var dependency : component.dependencies()) {
            switch (dependency) {
                case ComponentDependency.NullDependency _, ComponentDependency.PromisedProxyParameterDependency _ -> {}
                case ComponentDependency.SingleDependency singleDependency -> {
                    switch (singleDependency) {
                        case ComponentDependency.PromiseOfDependency _ -> {}
                        case ComponentDependency.TargetDependency targetDependency when targetDependency.claim().claimType() != DependencyClaim.DependencyClaimType.NODE_OF ->
                            result.add(targetDependency.component());
                        case ComponentDependency.TargetDependency _ -> {}
                        // a ValueOf that breaks a dependency cycle points to a component created later, it is not needed to create this one
                        case ComponentDependency.ValueOfDependency valueOfDependency when valueOfDependency.breaksCycle() -> {}
                        case ComponentDependency.ValueOfDependency valueOfDependency -> result.add(valueOfDependency.component());
                        case ComponentDependency.WrappedTargetDependency wrappedTargetDependency -> result.add(wrappedTargetDependency.component());
                    }
                }
                case ComponentDependency.AllOfDependency allOfDependency -> {
                    if (allOfDependency.claim().claimType() != DependencyClaim.DependencyClaimType.ALL_OF_PROMISE) {
                        for (var d : allOfDependency.getResolvedDependencies()) {
                            result.add(d.component());
                        }
                    }
                }
                case ComponentDependency.OneOfDependency oneOfDependency -> {
                    for (var singleDependency : oneOfDependency.dependencies()) {
                        switch (singleDependency) {
                            case ComponentDependency.PromiseOfDependency _ -> {}
                            case ComponentDependency.TargetDependency targetDependency -> result.add(targetDependency.component());
                            case ComponentDependency.ValueOfDependency valueOfDependency -> result.add(valueOfDependency.component());
                            case ComponentDependency.WrappedTargetDependency wrappedTargetDependency -> result.add(wrappedTargetDependency.component());
                        }
                    }
                }
                case ComponentDependency.GraphDependency _, ComponentDependency.TypeOfDependency _ -> {}
            }
        }
        var b = CodeBlock.builder();
        b.add("$T.of(", List.class);
        for (int i = 0; i < result.size(); i++) {
            if (i > 0) {
                b.add(", ");
            }
            b.add("$L", CodeBlock.of("$L", result.get(i).nodeRef(componentHolder)));
        }
        b.add(")");
        return b.build();
    }

    private CodeBlock getRefreshDependencies(String componentHolder, ResolvedComponent component) {
        var result = new ArrayList<ResolvedComponent>();
        if (component.conditionalRootOverride != null) {
            result.add(Objects.requireNonNull(conditions.get(component.conditionalRootOverride.declaration().condition())));
        }
        if (component.declaration().condition() != null) {
            var condition = Objects.requireNonNull(this.conditions.get(component.declaration().condition()));
            result.add(condition);
        }
        for (var parentConditionTag : component.parentConditions()) {
            var condition = Objects.requireNonNull(this.conditions.get(parentConditionTag));
            result.add(condition);
        }
        for (var dependency : component.dependencies()) {
            switch (dependency) {
                case ComponentDependency.NullDependency _, ComponentDependency.PromisedProxyParameterDependency _ -> {}
                case ComponentDependency.SingleDependency singleDependency -> {
                    switch (singleDependency) {
                        case ComponentDependency.PromiseOfDependency _, ComponentDependency.ValueOfDependency _ -> {
                            if (singleDependency.claim().claimType().isNullable()) {
                                var target = singleDependency.component();
                                if (target.declaration().condition() != null) {
                                    result.add(Objects.requireNonNull(this.conditions.get(target.declaration().condition())));
                                }
                                for (var tag : target.parentConditions()) {
                                    result.add(Objects.requireNonNull(this.conditions.get(tag)));
                                }
                            }
                        }
                        case ComponentDependency.TargetDependency targetDependency when targetDependency.claim().claimType() != DependencyClaim.DependencyClaimType.NODE_OF ->
                            result.add(targetDependency.component());
                        case ComponentDependency.TargetDependency _ -> {}
                        case ComponentDependency.WrappedTargetDependency wrappedTargetDependency -> result.add(wrappedTargetDependency.component());
                    }
                }
                case ComponentDependency.AllOfDependency allOfDependency -> {
                    if (allOfDependency.claim().claimType() == DependencyClaim.DependencyClaimType.ALL_OF_ONE) {
                        for (var resolved : allOfDependency.getResolvedDependencies()) {
                            result.add(Objects.requireNonNull(resolved.component()));
                        }
                    }
                }
                case ComponentDependency.OneOfDependency oneOfDependency -> {
                    for (var singleDependency : oneOfDependency.dependencies()) {
                        switch (singleDependency) {
                            case ComponentDependency.PromiseOfDependency _ -> {}
                            case ComponentDependency.TargetDependency targetDependency -> result.add(targetDependency.component());
                            case ComponentDependency.ValueOfDependency valueOfDependency -> result.add(valueOfDependency.component());
                            case ComponentDependency.WrappedTargetDependency wrappedTargetDependency -> result.add(wrappedTargetDependency.component());
                        }
                    }
                }
                case ComponentDependency.GraphDependency _, ComponentDependency.TypeOfDependency _ -> {}
            }
        }
        var b = CodeBlock.builder();
        b.add("$T.of(", List.class);
        for (int i = 0; i < result.size(); i++) {
            if (i > 0) {
                b.add(", ");
            }
            b.add("$L", result.get(i).nodeRef(componentHolder));
        }
        b.add(")");
        return b.build();
    }

}
