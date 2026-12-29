package io.koraframework.kora.app.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.NameUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.kora.app.annotation.processor.component.*;
import io.koraframework.kora.app.annotation.processor.declaration.ComponentDeclaration;
import io.koraframework.kora.app.annotation.processor.declaration.ComponentDeclarations;
import io.koraframework.kora.app.annotation.processor.declaration.DeclarationWithIndex;
import io.koraframework.kora.app.annotation.processor.exception.CircularDependencyException;
import io.koraframework.kora.app.annotation.processor.exception.DependencySourceFormatter;
import io.koraframework.kora.app.annotation.processor.exception.DuplicateDependencyException;
import io.koraframework.kora.app.annotation.processor.exception.UnresolvedDependencyException;
import io.koraframework.kora.app.annotation.processor.extension.ExtensionResult;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static io.koraframework.kora.app.annotation.processor.component.DependencyClaim.DependencyClaimType.*;

public class GraphBuilder {
    private static final Set<String> OBJECT_METHODS = Set.of("equals(java.lang.Object)", "hashCode()", "toString()");

    private final ProcessingContext ctx;
    private final RoundEnvironment roundEnv;
    private final TypeElement root;
    private final List<TypeElement> allModules;
    private final List<ComponentDeclaration> templates;
    private final List<DeclarationWithIndex> rootSet;

    private final ResolvedComponents resolvedComponents;
    private final Deque<ResolutionFrame> stack;
    private final ComponentDeclarations declarations;
    private final Map<ClassName, ResolvedComponent> conditionByTag;


    public GraphBuilder(ProcessingContext ctx, RoundEnvironment roundEnv, TypeElement root, List<TypeElement> allModules, List<ComponentDeclaration> sourceDeclarations, List<ComponentDeclaration> templates) {
        this.ctx = ctx;
        this.roundEnv = roundEnv;
        this.root = root;
        this.allModules = allModules;
        this.templates = templates;
        this.rootSet = new ArrayList<>();
        this.stack = new ArrayDeque<>();

        for (int i = 0; i < sourceDeclarations.size(); i++) {
            var maybeRoot = sourceDeclarations.get(i);
            var isRoot = AnnotationUtils.isAnnotationPresent(maybeRoot.source(), CommonClassNames.root)
                || maybeRoot instanceof ComponentDeclaration.AnnotatedComponent ac && AnnotationUtils.isAnnotationPresent(ac.typeElement(), CommonClassNames.root);
            if (isRoot) {
                this.stack.push(new ResolutionFrame.Root(maybeRoot, i));
                this.rootSet.add(new DeclarationWithIndex(maybeRoot, i));
            }
        }
        this.declarations = new ComponentDeclarations(ctx);
        for (var sourceDeclaration : sourceDeclarations) {
            this.declarations.add(sourceDeclaration);
        }
        this.resolvedComponents = new ResolvedComponents();
        this.conditionByTag = new HashMap<>();
    }

    public GraphBuilder(GraphBuilder from) {
        this.ctx = from.ctx;
        this.roundEnv = from.roundEnv;
        this.root = from.root;
        this.allModules = from.allModules;
        this.templates = new ArrayList<>(from.templates);
        this.rootSet = from.rootSet;
        this.stack = new ArrayDeque<>(from.stack);
        this.resolvedComponents = new ResolvedComponents(from.resolvedComponents);
        this.declarations = new ComponentDeclarations(from.declarations);
        this.conditionByTag = new HashMap<>(from.conditionByTag);
    }

    public sealed interface ResolutionFrame {
        record Root(ComponentDeclaration componentDeclaration, int componentDeclarationIdx) implements ResolutionFrame {}

        record Component(ComponentDeclaration declaration, int declarationIdx, List<DependencyClaim> dependenciesToFind, List<ComponentDependency> resolvedDependencies,
                         int currentDependency) implements ResolutionFrame {
            public Component(ComponentDeclaration declaration, int declarationIdx, List<DependencyClaim> dependenciesToFind) {
                this(declaration, declarationIdx, dependenciesToFind, new ArrayList<>(dependenciesToFind.size()), 0);
            }

            public Component withCurrentDependency(int currentDependency) {
                return new Component(declaration, declarationIdx, dependenciesToFind, resolvedDependencies, currentDependency);
            }
        }
    }


    public ResolvedGraph build() {
        if (rootSet.isEmpty()) {
            throw new ProcessingErrorException(
                """
                    @KoraApp has no root components.

                    Fix:
                      - Check that modules with @Root components are plugged-in.
                      - Annotate at least one component or module method with @Root.
                      - Check that root component is visible from this @KoraApp module set.
                    """.stripTrailing(),
                root
            );
        }
        frame:
        while (!stack.isEmpty()) {
            var frame = stack.removeLast();
            if (frame instanceof ResolutionFrame.Root(var decl, var declIdx)) {
                if (resolvedComponents.getByDeclarationIndex(declIdx) != null) {
                    // resolved
                    continue;
                }
                stack.add(new ResolutionFrame.Component(
                    decl, declIdx, ComponentDependencyHelper.parseDependencyClaims(ctx, decl)
                ));
                stack.addAll(findInterceptors(ctx, resolvedComponents, stack, decl));
                continue;
            }

            var componentFrame = (ResolutionFrame.Component) frame;
            var declaration = componentFrame.declaration();
            var dependenciesToFind = componentFrame.dependenciesToFind();
            var resolvedDependencies = componentFrame.resolvedDependencies();
            if (checkCycle(declaration)) {
                continue;
            }
            var componentCondition = declaration.condition();
            condition:
            if (componentCondition != null) {
                var resolvedCondition = this.conditionByTag.get(componentCondition);
                if (resolvedCondition != null) {
                    break condition;
                }
                var conditionDeclarations = declarations.getByType(CommonClassNames.graphCondition)
                    .stream()
                    .filter(d -> componentCondition.canonicalName().equals(d.declaration().tag()))
                    .toList();
                if (conditionDeclarations.isEmpty()) {
                    throw new ProcessingErrorException("""
                        Component condition cannot be resolved:
                          required condition tag: @Tag(%s.class)
                          component: %s

                        Fix:
                          - Add a GraphCondition component with this tag.
                          - Include a module that provides this GraphCondition.
                          - Check that @Conditional uses the intended tag.
                        """.formatted(componentCondition, declaration.declarationString()).stripTrailing(), declaration.source());
                }
                if (conditionDeclarations.size() > 1) {
                    var str = conditionDeclarations.stream().map(d -> "  - " + d.declaration().declarationString()).collect(Collectors.joining("\n"));
                    throw new ProcessingErrorException("""
                        Multiple GraphCondition components match condition tag:
                          required condition tag: @Tag(%s.class)
                          component: %s

                        Candidates:
                        %s

                        Fix:
                          - Keep only one GraphCondition for this tag.
                          - Use different @Tag(...) values for different conditions.
                        """.formatted(componentCondition, declaration.declarationString(), str).stripTrailing(), declaration.source());
                }
                var conditionDeclaration = conditionDeclarations.getFirst();
                resolvedCondition = this.resolvedComponents.getByDeclaration(conditionDeclaration);
                if (resolvedCondition == null) {
                    this.addResolveComponentFrame(componentFrame, conditionDeclaration);
                    continue frame;
                } else {
                    this.conditionByTag.put(componentCondition, resolvedCondition);
                }
            }

            dependency:
            for (int currentDependency = componentFrame.currentDependency(); currentDependency < dependenciesToFind.size(); currentDependency++) {
                var dependencyClaim = dependenciesToFind.get(currentDependency);
                if (dependencyClaim.claimType() == ALL_OF_ONE || dependencyClaim.claimType() == ALL_OF_PROMISE || dependencyClaim.claimType() == ALL_OF_VALUE) {
                    var allOfDependency = processAllOf(componentFrame, currentDependency);
                    if (allOfDependency == null) {
                        continue frame;
                    } else {
                        resolvedDependencies.add(allOfDependency);
                        continue dependency;
                    }
                }
                if (dependencyClaim.claimType() == TYPE_REF) {
                    resolvedDependencies.add(new ComponentDependency.TypeOfDependency(dependencyClaim));
                    continue dependency;
                }
                if (dependencyClaim.claimType() == GRAPH) {
                    resolvedDependencies.add(new ComponentDependency.GraphDependency(dependencyClaim));
                    continue dependency;
                }
                var dependencyDeclarations = GraphResolutionHelper.findDependencyDeclarations(ctx, this.declarations, dependencyClaim);
                if (!dependencyDeclarations.isEmpty()) {
                    final DeclarationWithIndex dependencyDeclaration;
                    if (dependencyDeclarations.size() == 1) {
                        dependencyDeclaration = dependencyDeclarations.getFirst();
                    } else {
                        var nonDefaultComponents = dependencyDeclarations.stream()
                            .filter(Predicate.not(d -> d.declaration().isDefault()))
                            .toList();
                        if (nonDefaultComponents.size() == 1) {
                            dependencyDeclaration = nonDefaultComponents.getFirst();
                        } else {
                            var allConditional = nonDefaultComponents.stream().allMatch(d -> d.declaration().condition() != null);
                            if (allConditional) {
                                var resolvedConditional = new ArrayList<ResolvedComponent>();
                                for (var nonDefaultComponent : nonDefaultComponents) {
                                    var resolved = resolvedComponents.getByDeclaration(nonDefaultComponent);
                                    if (resolved != null) {
                                        resolvedConditional.add(resolved);
                                    } else {
                                        this.addResolveComponentFrame(componentFrame.withCurrentDependency(currentDependency), nonDefaultComponent);
                                        continue frame;
                                    }
                                }
                                resolvedDependencies.add(GraphResolutionHelper.toOneOfDependency(ctx, resolvedConditional, dependencyClaim));
                                continue dependency;
                            }
                            throw new DuplicateDependencyException(ctx.elements, dependencyClaim, declaration, dependencyDeclarations.stream().map(DeclarationWithIndex::declaration).toList());
                        }
                    }
                    var resolved = resolvedComponents.getByDeclaration(dependencyDeclaration);
                    if (resolved != null) {
                        resolvedDependencies.add(GraphResolutionHelper.toDependency(ctx, resolved, dependencyClaim));
                        continue dependency;
                    } else {
                        this.addResolveComponentFrame(componentFrame.withCurrentDependency(currentDependency), dependencyDeclaration);
                        continue frame;
                    }
                }
                var matchingTemplates = GraphResolutionHelper.findDependencyDeclarationsFromTemplate(ctx, declaration, templates, dependencyClaim);
                if (!matchingTemplates.isEmpty()) {
                    if (matchingTemplates.size() == 1) {
                        var template = matchingTemplates.getFirst();
                        var idx = this.declarations.add(template);
                        this.addResolveComponentFrame(componentFrame.withCurrentDependency(currentDependency), new DeclarationWithIndex(template, idx));
                        continue frame;
                    }
                    UnresolvedDependencyException exception = null;
                    var results = new ArrayList<ResolvedGraph>(matchingTemplates.size());
                    var resolvedTemplates = new ArrayList<ComponentDeclaration>(matchingTemplates.size());
                    for (var template : matchingTemplates) {
                        var fork = new GraphBuilder(this);
                        var idx = fork.declarations.add(template);
                        fork.addResolveComponentFrame(componentFrame.withCurrentDependency(currentDependency), new DeclarationWithIndex(template, idx));

                        try {
                            results.add(fork.build());
                            resolvedTemplates.add(template);
                        } catch (UnresolvedDependencyException e) {
                            if (exception != null) {
                                exception.addSuppressed(e);
                            } else {
                                exception = e;
                            }
                        }
                    }
                    if (results.size() == 1) {
                        return results.get(0);
                    }
                    if (results.size() > 1) {
                        throw new DuplicateDependencyException(ctx.elements, dependencyClaim, declaration, resolvedTemplates);
                    }
                    throw exception;
                }
                if (dependencyClaim.claimType().isNullable()) {
                    resolvedDependencies.add(new ComponentDependency.NullDependency(dependencyClaim));
                    continue dependency;
                }
                if (dependencyClaim.type().toString().startsWith("java.util.Optional<")) {
                    var optionalDeclaration = new ComponentDeclaration.OptionalComponent(dependencyClaim.type(), dependencyClaim.tag());
                    var declIdx = this.declarations.add(optionalDeclaration);
                    stack.addLast(componentFrame.withCurrentDependency(currentDependency));
                    stack.addLast(new ResolutionFrame.Component(
                        optionalDeclaration, declIdx, List.of(ComponentDependencyHelper.parseClaim(componentFrame.declaration().source(), ((DeclaredType) dependencyClaim.type()).getTypeArguments().get(0), dependencyClaim.tag(), true))
                    ));
                    continue frame;
                }
                var extension = ctx.extensions.findExtension(roundEnv, dependencyClaim.type(), dependencyClaim.tag());
                if (extension != null) {
                    ExtensionResult extensionResult;
                    try {
                        extensionResult = Objects.requireNonNull(extension.generateDependency());
                    } catch (IOException e) {
                        throw new ProcessingErrorException("""
                            Extension failed to generate dependency:
                              dependency: %s
                              cause:      %s%s

                            Fix:
                              - Check earlier errors from the extension annotation processor.
                              - If no earlier errors exist, report this as a Kora extension bug.
                            """.formatted(
                                DependencySourceFormatter.type(dependencyClaim.type()),
                                e,
                                DependencySourceFormatter.requiredAtSection(declaration, dependencyClaim.source())
                            ).stripTrailing(), dependencyClaim.source() == null ? declaration.source() : dependencyClaim.source());
                    }
                    var extensionComponent = switch (extensionResult) {
                        case ExtensionResult.CodeBlockResult codeBlockResult -> ComponentDeclaration.fromExtension(codeBlockResult);
                        case ExtensionResult.GeneratedResult generated -> ComponentDeclaration.fromExtension(ctx, generated);
                    };
                    if (extensionComponent.isTemplate()) {
                        templates.add(extensionComponent);
                    } else {
                        this.declarations.add(extensionComponent);
                    }
                    stack.addLast(componentFrame.withCurrentDependency(currentDependency));
                    continue frame;
                }
                var hints = ctx.dependencyModuleHintProvider.findHints(dependencyClaim.type(), dependencyClaim.tag());
                var sameTypeDifferentTag = GraphResolutionHelper.findSameTypeDeclarationsWithDifferentTags(ctx, this.declarations, dependencyClaim);

                throw new UnresolvedDependencyException(
                    ctx.elements,
                    root,
                    declaration,
                    dependencyClaim,
                    new ArrayDeque<>(stack),
                    hints,
                    sameTypeDifferentTag
                );
            }

            resolvedComponents.add(componentFrame.declarationIdx, declaration, resolvedDependencies);
        }
        for (var component : resolvedComponents.components()) {
            for (var dependency : component.dependencies()) {
                if (dependency instanceof ComponentDependency.AllOfDependency allOf) {
                    var dependencyDeclarations = GraphResolutionHelper.findDependencyDeclarations(ctx, declarations, allOf.claim());
                    var dependencies = GraphResolutionHelper.findDependenciesForAllOf(ctx, allOf.claim(), dependencyDeclarations, resolvedComponents);
                    for (var resolvedDependency : dependencies) {
                        if (resolvedDependency.component().index() > component.index()) {
                            throw new ProcessingErrorException(
                                """
                                    All<T> dependency appeared in graph after the component that requests it.

                                    This is an internal graph ordering limitation.

                                    Fix:
                                      - Move the component that provides the All<T> item so it is reachable before the requesting component.
                                      - If this graph should be valid, please report this as a Kora bug with the dependency path.
                                    """.stripTrailing(),
                                resolvedDependency.component().declaration().source()
                            );
                        }
                    }
                    allOf.addResolved(dependencies);
                }
                if (dependency instanceof ComponentDependency.PromisedProxyParameterDependency proxy) {
                    var componentDeclarations = GraphResolutionHelper.findDependencyDeclarations(ctx, declarations, proxy.claim());
                    if (componentDeclarations.size() != 1) {
                        throw new IllegalStateException("Kora internal error: promised proxy dependency expected exactly one target declaration, got " + componentDeclarations.size() + " for " + proxy.claim());
                    }
                    var realDependency = Objects.requireNonNull(resolvedComponents.getByDeclaration(componentDeclarations.getFirst()));
                    proxy.setPromised(realDependency);
                }
            }
        }
        // todo All<T> may appear earlier than some indirectly resolved DefaultComponent components, we can try to reorder graph here

        // we should move conditions as early in graph as possible
        this.resolvedComponents.processConditions(this.conditionByTag);
        for (var component : this.resolvedComponents.components().reversed()) {
            component.processCondition();
        }

        return new ResolvedGraph(root, allModules, this.resolvedComponents.components(), conditionByTag);
    }

    private void addResolveComponentFrame(ResolutionFrame.Component currentFrame, DeclarationWithIndex declaration) {
        stack.addLast(currentFrame);
        stack.addLast(new ResolutionFrame.Component(
            declaration.declaration(), declaration.index(), ComponentDependencyHelper.parseDependencyClaims(ctx, declaration.declaration())
        ));
        stack.addAll(findInterceptors(ctx, resolvedComponents, stack, declaration.declaration()));
    }

    @Nullable
    private ComponentDependency processAllOf(ResolutionFrame.Component componentFrame, int currentDependency) {
        var dependencyClaim = componentFrame.dependenciesToFind().get(currentDependency);
        var dependencies = GraphResolutionHelper.findDependencyDeclarations(ctx, declarations, dependencyClaim);
        for (var dependency : dependencies) {
            if (dependency.declaration().isDefault() && dependencies.size() > 1) {
                // we should not force default component resolving if there are other candidates
                // it may appear later as direct dependency though, but let us just not think about it right now
                continue;
            }
            var resolved = resolvedComponents.getByDeclaration(dependency);
            if (resolved != null) {
                continue;
            }
            addResolveComponentFrame(componentFrame.withCurrentDependency(currentDependency), dependency);
            return null;
        }
        if (dependencyClaim.claimType() == ALL_OF_ONE) {
            return new ComponentDependency.AllOfDependency(dependencyClaim);
        }
        if (dependencyClaim.claimType() == ALL_OF_VALUE) {
            return new ComponentDependency.AllOfDependency(dependencyClaim);
        }
        if (dependencyClaim.claimType() == ALL_OF_PROMISE) {
            return new ComponentDependency.AllOfDependency(dependencyClaim);
        }
        throw new IllegalStateException("Kora internal error: processAllOf called for non-All dependency claim: " + dependencyClaim);
    }

    private List<ResolutionFrame.Component> findInterceptors(ProcessingContext ctx, ResolvedComponents resolvedComponents, Deque<ResolutionFrame> resolutionStack, ComponentDeclaration declaration) {
        return GraphResolutionHelper.findInterceptorDeclarations(ctx, this.declarations.interceptors(), declaration.type())
            .stream()
            .filter(declarationWithIndex -> resolvedComponents.getByDeclaration(declarationWithIndex) == null && resolutionStack.stream().noneMatch(rf -> rf instanceof ResolutionFrame.Component c && c.declarationIdx == declarationWithIndex.index()))
            .map(declarationWithIndex -> new ResolutionFrame.Component(declarationWithIndex.declaration(), declarationWithIndex.index(), ComponentDependencyHelper.parseDependencyClaims(ctx, declarationWithIndex.declaration())))
            .toList();
    }

    private static ComponentDeclaration generatePromisedProxy(ProcessingContext ctx, TypeElement typeElement) {
        var packageElement = ctx.elements.getPackageOf(typeElement);
        var resultClassName = NameUtils.generatedType(typeElement, CommonClassNames.promisedProxy);
        var alreadyGenerated = ctx.elements.getTypeElement(packageElement.getQualifiedName() + "." + resultClassName);
        if (alreadyGenerated != null) {
            return new ComponentDeclaration.PromisedProxyComponent(typeElement, ClassName.get(packageElement.getQualifiedName().toString(), resultClassName));
        }

        var typeMirror = typeElement.asType();
        var typeName = TypeName.get(typeMirror);
        var promiseType = ParameterizedTypeName.get(CommonClassNames.promiseOf, WildcardTypeName.subtypeOf(typeName));
        var type = TypeSpec.classBuilder(resultClassName)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addField(promiseType, "promise", Modifier.PRIVATE, Modifier.FINAL)
            .addField(typeName, "delegate", Modifier.PRIVATE, Modifier.VOLATILE)
            .addSuperinterface(ParameterizedTypeName.get(CommonClassNames.promisedProxy, typeName))
            .addSuperinterface(CommonClassNames.refreshListener)
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(promiseType, "promise")
                .addStatement("this.promise = promise")
                .build())
            .addMethod(MethodSpec.methodBuilder("graphRefreshed")
                .addModifiers(Modifier.PUBLIC)
                .addAnnotation(Override.class)
                .addStatement("this.delegate = null")
                .addStatement("this.getProxyDelegate()")
                .build())
            .addMethod(MethodSpec.methodBuilder("getProxyDelegate")
                .addModifiers(Modifier.PRIVATE)
                .returns(typeName)
                .addCode(CodeBlock.builder()
                    .addStatement("var delegate = this.delegate")
                    .beginControlFlow("if (delegate == null)")
                    .addStatement("delegate = this.promise.get().get()")
                    .addStatement("this.delegate = delegate")
                    .endControlFlow()
                    .addStatement("return delegate")
                    .build())
                .build());
        for (var typeParameter : typeElement.getTypeParameters()) {
            type.addTypeVariable(TypeVariableName.get(typeParameter));
        }
        if (typeElement.getKind() == ElementKind.INTERFACE) {
            type.addSuperinterface(typeName);
        } else {
            type.superclass(typeName);
        }
        var proxyMethods = proxyMethods(ctx, typeElement);
        var lifecycleMethods = new ArrayList<ExecutableElement>();
        for (var methods : proxyMethods.overridden()) {
            var methodElement = methods.getFirst();
            var method = overriding(ctx, (DeclaredType) typeMirror, methods);
            if (isLifecycleMethod(ctx, typeMirror, methodElement)) {
                lifecycleMethods.add(methodElement);
                type.addMethod(method.build());
                continue;
            }
            if (methodElement.getReturnType().getKind() != TypeKind.VOID) {
                method.addCode("return ");
            }
            method.addCode("this.getProxyDelegate().$L(", methodElement.getSimpleName());

            for (int i = 0; i < methodElement.getParameters().size(); i++) {
                if (i > 0) {
                    method.addCode(", ");
                }
                method.addCode(methodElement.getParameters().get(i).getSimpleName().toString());
            }
            method.addCode(");\n");
            type.addMethod(method.build());
        }
        if (!proxyMethods.notDelegated().isEmpty()) {
            ctx.messager.printMessage(Diagnostic.Kind.WARNING, """
                Proxy that breaks a dependency cycle does not delegate some methods:
                  type:    %s
                  methods:%s

                A final method cannot be overridden, and a method with a body is delegated only when the type declares it.
                A call to such a method runs on the proxy and not on the component.
                If init(), release() or close() is among them, the graph calls it on the proxy as well as on the component.

                Fix:
                  - Override the inherited methods in this type, make the final ones non-final.
                  - Depend on an interface that declares these methods.
                """.formatted(DependencySourceFormatter.type(typeMirror), methodList(proxyMethods.notDelegated())).stripTrailing(), typeElement);
        }
        if (!lifecycleMethods.isEmpty()) {
            ctx.messager.printMessage(Diagnostic.Kind.WARNING, """
                Proxy that breaks a dependency cycle ignores calls to lifecycle methods:
                  type:    %s
                  methods:%s

                These methods do nothing on the proxy, because the graph itself calls them on the component.
                A component that got the proxy cannot use them to start or stop this component.

                Fix:
                  - Do not call these methods from other components.
                  - Declare a separate method for the work that other components have to start.
                """.formatted(DependencySourceFormatter.type(typeMirror), methodList(lifecycleMethods)).stripTrailing(), typeElement);
        }
        var javaFile = JavaFile.builder(packageElement.getQualifiedName().toString(), type.build());
        try {
            javaFile.build().writeTo(ctx.filer);
        } catch (IOException e) {
            throw new IllegalStateException("Kora internal error: failed to write promised proxy component for " + typeElement.getQualifiedName(), e);
        }
        return new ComponentDeclaration.PromisedProxyComponent(typeElement, ClassName.get(packageElement.getQualifiedName().toString(), resultClassName));
    }

    /**
     * Instance methods of a type from the point of view of its promised proxy.
     *
     * @param overridden     methods the proxy delegates to the component: declared in the type itself, or inherited and not implemented.
     *                       An abstract method inherited from several supertypes is one element with all its declarations
     * @param notDelegated   methods the proxy leaves as they are, so they run on the proxy
     * @param notOverridable methods the proxy has to override and cannot
     */
    private record ProxyMethods(List<List<ExecutableElement>> overridden, List<ExecutableElement> notDelegated, List<ExecutableElement> notOverridable) {}

    private static ProxyMethods proxyMethods(ProcessingContext ctx, TypeElement typeElement) {
        var methodsBySignature = ElementFilter.methodsIn(ctx.elements.getAllMembers(typeElement)).stream()
            .filter(m -> !m.getModifiers().contains(Modifier.PRIVATE) && !m.getModifiers().contains(Modifier.STATIC))
            .filter(m -> !((TypeElement) m.getEnclosingElement()).getQualifiedName().contentEquals(Object.class.getCanonicalName()))
            .collect(Collectors.groupingBy(m -> signature(ctx, typeElement, m), LinkedHashMap::new, Collectors.toList()));
        var result = new ProxyMethods(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (var entry : methodsBySignature.entrySet()) {
            var classMethods = entry.getValue().stream().filter(m -> m.getEnclosingElement().getKind() != ElementKind.INTERFACE).toList();
            var methods = classMethods.isEmpty() ? entry.getValue() : classMethods;
            var method = methods.stream().filter(m -> !m.getModifiers().contains(Modifier.ABSTRACT)).findFirst().orElse(methods.getFirst());
            var isFinal = method.getModifiers().contains(Modifier.FINAL);
            var isAbstract = method.getModifiers().contains(Modifier.ABSTRACT);
            var isAccessible = method.getModifiers().contains(Modifier.PUBLIC) || ctx.elements.getPackageOf(method).equals(ctx.elements.getPackageOf(typeElement));
            if (entry.getKey().equals("graphRefreshed()")) {
                if (isFinal) {
                    result.notOverridable().add(method);
                }
            } else if (!isAccessible || isAbstract && isErased(ctx, typeElement, method)) {
                if (isAbstract) {
                    result.notOverridable().add(method);
                }
            } else if (method.getEnclosingElement().equals(typeElement) && !isFinal) {
                result.overridden().add(List.of(method));
            } else if (isAbstract) {
                if (!OBJECT_METHODS.contains(entry.getKey())) {
                    result.overridden().add(entry.getValue());
                }
            } else {
                result.notDelegated().add(method);
            }
        }
        return result;
    }

    private static String signature(ProcessingContext ctx, TypeElement typeElement, ExecutableElement method) {
        var methodType = (ExecutableType) ctx.types.asMemberOf((DeclaredType) typeElement.asType(), method);
        return method.getSimpleName() + methodType.getParameterTypes().stream()
            .map(t -> ctx.types.erasure(t).toString())
            .collect(Collectors.joining(",", "(", ")"));
    }

    /**
     * A generic method inherited through a raw supertype loses its type parameters, so it cannot be overridden with the declared signature.
     */
    private static boolean isErased(ProcessingContext ctx, TypeElement typeElement, ExecutableElement method) {
        var methodType = (ExecutableType) ctx.types.asMemberOf((DeclaredType) typeElement.asType(), method);
        return methodType.getTypeVariables().size() != method.getTypeParameters().size();
    }

    private static String methodList(List<ExecutableElement> methods) {
        return methods.stream().map(m -> "\n    - " + DependencySourceFormatter.compactSignature(m)).collect(Collectors.joining());
    }

    /**
     * Overrides an abstract method that is declared in several supertypes: the result has the most specific return type
     * and throws only what every declaration allows.
     */
    private static MethodSpec.Builder overriding(ProcessingContext ctx, DeclaredType type, List<ExecutableElement> methods) {
        if (methods.size() == 1) {
            return MethodSpec.overriding(methods.getFirst(), type, ctx.types);
        }
        var methodTypes = methods.stream().map(m -> (ExecutableType) ctx.types.asMemberOf(type, m)).toList();
        var mostSpecific = 0;
        for (int i = 1; i < methods.size(); i++) {
            if (ctx.types.isAssignable(methodTypes.get(i).getReturnType(), methodTypes.get(mostSpecific).getReturnType())) {
                mostSpecific = i;
            }
        }
        var exceptions = methodTypes.stream()
            .flatMap(m -> m.getThrownTypes().stream())
            .filter(e -> methodTypes.stream().allMatch(m -> m.getThrownTypes().stream().anyMatch(t -> ctx.types.isSubtype(e, t))))
            .map(TypeName::get)
            .distinct()
            .toList();
        var method = MethodSpec.overriding(methods.get(mostSpecific), type, ctx.types).build();
        return MethodSpec.methodBuilder(method.name())
            .addAnnotations(method.annotations())
            .addModifiers(method.modifiers())
            .addTypeVariables(method.typeVariables())
            .returns(method.returnType())
            .addParameters(method.parameters())
            .varargs(method.varargs())
            .addExceptions(exceptions);
    }

    /**
     * The graph calls {@code init()} and {@code release()} on every component that is a {@code Lifecycle}. A promised proxy leaves them empty:
     * the graph calls them on the real component as well, and it does not exist yet when the proxy is initialized.
     */
    private static boolean isLifecycleMethod(ProcessingContext ctx, TypeMirror type, ExecutableElement method) {
        return method.getParameters().isEmpty()
            && (method.getSimpleName().contentEquals("init") || method.getSimpleName().contentEquals("release"))
            && ctx.types.isAssignable(type, ctx.elements.getTypeElement(CommonClassNames.lifecycle.canonicalName()).asType());
    }

    private static boolean hasNoArgConstructor(ProcessingContext ctx, TypeElement typeElement) {
        var runtimeException = ctx.elements.getTypeElement(RuntimeException.class.getCanonicalName()).asType();
        var error = ctx.elements.getTypeElement(Error.class.getCanonicalName()).asType();
        return ElementFilter.constructorsIn(typeElement.getEnclosedElements()).stream()
            .filter(c -> !c.getModifiers().contains(Modifier.PRIVATE))
            .filter(c -> c.getThrownTypes().stream().allMatch(e -> ctx.types.isSubtype(e, runtimeException) || ctx.types.isSubtype(e, error)))
            .anyMatch(c -> c.getParameters().isEmpty() || c.isVarArgs() && c.getParameters().size() == 1);
    }

    private CircularDependencyException cycleException(ResolutionFrame.Component cycleStart, ResolutionFrame.Component requester, DependencyClaim claim, String note, @Nullable String fix) {
        // frames from the first occurrence of the component up to the requester form the cycle
        var cycle = new ArrayList<ComponentDeclaration>();
        var inCycle = false;
        for (var frame : stack) {
            if (frame == cycleStart) {
                inCycle = true;
            }
            if (inCycle && frame instanceof ResolutionFrame.Component component) {
                cycle.add(component.declaration());
            }
        }
        cycle.add(cycleStart.declaration());
        return new CircularDependencyException(ctx.elements, cycle, cycleStart.declaration(), requester.declaration(), claim, note, fix);
    }

    private boolean checkCycle(ComponentDeclaration declaration) {
        var prevFrame = stack.peekLast();
        if (!(prevFrame instanceof ResolutionFrame.Component prevComponent)) {
            return false;
        }
        if (prevComponent.dependenciesToFind().isEmpty()) {
            return false;
        }
        var dependencyClaim = prevComponent.dependenciesToFind().get(prevComponent.currentDependency());
        var dependencyClaimType = dependencyClaim.type();
        var dependencyClaimTypeElement = ctx.types.asElement(dependencyClaimType);
        if (!(ctx.types.isAssignable(declaration.type(), dependencyClaimType) || ctx.serviceTypeHelper.isAssignableToUnwrapped(declaration.type(), dependencyClaimType) || ctx.serviceTypeHelper.isInterceptor(declaration.type()) || ctx.serviceTypeHelper.isCondition(declaration.type()))) {
            throw new CircularDependencyException(ctx.elements, List.of(prevComponent.declaration(), declaration), declaration, prevComponent.declaration(), dependencyClaim, null, null);
        }
        for (var inStackFrame : stack) {
            if (!(inStackFrame instanceof ResolutionFrame.Component componentFrame) || componentFrame.declaration() != declaration) {
                continue;
            }
            if (dependencyClaim.type().getKind() != TypeKind.DECLARED) {
                throw cycleException(componentFrame, prevComponent, dependencyClaim, "Dependency type is not a class or interface, so Kora cannot break the cycle with a proxy.", null);
            }
            if (dependencyClaimTypeElement.getKind() != ElementKind.INTERFACE && (dependencyClaimTypeElement.getKind() != ElementKind.CLASS || dependencyClaimTypeElement.getModifiers().contains(Modifier.FINAL))) {
                throw cycleException(componentFrame, prevComponent, dependencyClaim, "Kora can break a cycle with a proxy only for interface or non-final class dependency, but %s is final.".formatted(DependencySourceFormatter.type(dependencyClaimType)),
                    "Depend on an interface implemented by %s instead of the class itself, or make the class non-final, so Kora can break the cycle with a proxy.".formatted(DependencySourceFormatter.type(dependencyClaimType)));
            }
            // a promised proxy can only stand in for a single component, so a cycle going through
            // All<T>/TypeRef<T>/Graph can not be broken this way and has to be reported as is
            if (!dependencyClaim.claimType().isProxyable()) {
                throw cycleException(componentFrame, prevComponent, dependencyClaim, "Cycle goes through All<T>, TypeRef<T> or Graph dependency, which cannot be replaced with a proxy.",
                    "Use All<ValueOf<T>> or All<PromiseOf<T>> instead of All<T> to get the components lazily.");
            }
            var typeElement = (TypeElement) dependencyClaimTypeElement;
            var type = DependencySourceFormatter.type(dependencyClaimType);
            if (typeElement.getModifiers().contains(Modifier.SEALED)) {
                throw cycleException(componentFrame, prevComponent, dependencyClaim, "Kora can break a cycle with a proxy only for a type that is not sealed, but %s is sealed.".formatted(type),
                    "Depend on a non-sealed interface instead of %s, so Kora can break the cycle with a proxy.".formatted(type));
            }
            if (typeElement.getKind() == ElementKind.CLASS && !hasNoArgConstructor(ctx, typeElement)) {
                throw cycleException(componentFrame, prevComponent, dependencyClaim, "Kora can break a cycle with a proxy of a class only if the class has a non-private no-argument constructor without checked exceptions, but %s has none.".formatted(type),
                    "Depend on an interface implemented by %s instead of the class itself, or add such a constructor to it, so Kora can break the cycle with a proxy.".formatted(type));
            }
            var notOverridable = proxyMethods(ctx, typeElement).notOverridable();
            if (!notOverridable.isEmpty()) {
                throw cycleException(componentFrame, prevComponent, dependencyClaim, "Kora can break a cycle with a proxy only if the proxy can override graphRefreshed() and all abstract methods, but in %s it cannot override: %s.".formatted(type, notOverridable.stream().map(DependencySourceFormatter::compactSignature).collect(Collectors.joining(", "))),
                    "Depend on another interface implemented by the component instead of %s, so Kora can break the cycle with a proxy.".formatted(type));
            }
            var proxyDependencyClaim = new DependencyClaim(
                dependencyClaimType, CommonClassNames.promisedProxy.canonicalName(), dependencyClaim.claimType()
            );
            var declarations = GraphResolutionHelper.findDependencyDeclarations(ctx, this.declarations, proxyDependencyClaim);
            if (!declarations.isEmpty()) {
                if (declarations.size() > 1) {
                    throw new IllegalStateException("Kora internal error: promised proxy declaration is ambiguous for " + proxyDependencyClaim + ", declarations: " + declarations);
                }
                var decl = declarations.getFirst();
                var resolved = resolvedComponents.getByDeclaration(decl);
                if (resolved == null) {
                    throw new IllegalStateException("Kora internal error: promised proxy declaration was found but is not resolved: " + decl.declaration().declarationString());
                }
                stack.removeLast();
                prevComponent.resolvedDependencies().add(GraphResolutionHelper.toDependency(ctx, resolved, dependencyClaim));
                stack.addLast(prevComponent.withCurrentDependency(prevComponent.currentDependency() + 1));
                return true;
            }
            var proxyComponentDeclarations = GraphResolutionHelper.findDependencyDeclarationsFromTemplate(
                ctx, declaration, templates, proxyDependencyClaim
            );
            final int declIdx;
            final ComponentDeclaration proxyComponentDeclaration;
            if (proxyComponentDeclarations.isEmpty()) {
                var generatedDeclaration = generatePromisedProxy(ctx, (TypeElement) dependencyClaimTypeElement);
                if (generatedDeclaration.isTemplate()) {
                    templates.add(generatedDeclaration);
                    proxyComponentDeclarations = GraphResolutionHelper.findDependencyDeclarationsFromTemplate(
                        ctx, declaration, templates, proxyDependencyClaim
                    );
                    if (proxyComponentDeclarations.size() != 1) {
                        throw new IllegalStateException("Kora internal error: generated promised proxy template expected one declaration, got " + proxyComponentDeclarations.size() + " for " + proxyDependencyClaim);
                    }
                    proxyComponentDeclaration = proxyComponentDeclarations.getFirst();
                    declIdx = this.declarations.add(proxyComponentDeclaration);
                } else {
                    proxyComponentDeclaration = generatedDeclaration;
                    declIdx = this.declarations.add(generatedDeclaration);
                }
            } else {
                if (proxyComponentDeclarations.size() > 1) {
                    throw new IllegalStateException("Kora internal error: promised proxy template is ambiguous for " + proxyDependencyClaim + ", declarations: " + proxyComponentDeclarations);
                }
                proxyComponentDeclaration = proxyComponentDeclarations.getFirst();
                declIdx = this.declarations.add(proxyComponentDeclaration);
            }
            resolvedComponents.add(declIdx, proxyComponentDeclaration, List.of(new ComponentDependency.PromisedProxyParameterDependency(declaration, new DependencyClaim(
                declaration.type(),
                declaration.tag(),
                ONE_REQUIRED
            ))));
            return true;
        }
        return false;
    }
}
