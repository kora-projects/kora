package io.koraframework.kora.app.ksp

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.isOpen
import com.google.devtools.ksp.isProtected
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.*
import io.koraframework.kora.app.ksp.GraphResolutionHelper.findDependencyDeclarationsFromTemplate
import io.koraframework.kora.app.ksp.component.*
import io.koraframework.kora.app.ksp.component.DependencyClaim.DependencyClaimType.*
import io.koraframework.kora.app.ksp.declaration.ComponentDeclaration
import io.koraframework.kora.app.ksp.declaration.ComponentDeclarations
import io.koraframework.kora.app.ksp.declaration.DeclarationWithIndex
import io.koraframework.kora.app.ksp.exception.CircularDependencyException
import io.koraframework.kora.app.ksp.exception.DependencySourceFormatter
import io.koraframework.kora.app.ksp.exception.DuplicateDependencyException
import io.koraframework.kora.app.ksp.exception.UnresolvedDependencyException
import io.koraframework.kora.app.ksp.extension.ExtensionResult
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.FunctionUtils.isSuspend
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.exception.ProcessingErrorException
import io.koraframework.ksp.common.getOuterClassesAsPrefix
import java.util.*


class GraphBuilder {
    val ctx: ProcessingContext
    val root: KSClassDeclaration
    val allModules: List<KSClassDeclaration>
    val componentDeclarations: ComponentDeclarations
    val templateDeclarations: MutableList<ComponentDeclaration>
    val rootSet: List<DeclarationWithIndex>
    val resolvedComponents: ResolvedComponents
    val stack: Deque<ResolutionFrame>
    val conditionByTag: MutableMap<ClassName, ResolvedComponent>
    private val conditionalRootOverrides: Map<Int, DeclarationWithIndex>
    private val deferredDependencies: MutableList<DeferredDependency>

    /**
     * ValueOf/PromiseOf dependency that breaks a cycle: it points to a component that is resolved later,
     * so it is put into the resolved dependency list once the whole graph is resolved
     */
    private data class DeferredDependency(val dependencies: MutableList<ComponentDependency>, val position: Int, val claim: DependencyClaim, val declarationIdx: Int)

    constructor(from: GraphBuilder) {
        this.ctx = from.ctx
        this.root = from.root
        this.rootSet = from.rootSet
        this.conditionalRootOverrides = from.conditionalRootOverrides
        this.allModules = from.allModules
        this.componentDeclarations = ComponentDeclarations(from.componentDeclarations)
        this.templateDeclarations = ArrayList(from.templateDeclarations)
        this.resolvedComponents = ResolvedComponents(from.resolvedComponents)
        this.stack = ArrayDeque(from.stack)
        this.conditionByTag = HashMap(from.conditionByTag)
        this.deferredDependencies = ArrayList(from.deferredDependencies)
    }

    constructor(
        ctx: ProcessingContext,
        root: KSClassDeclaration,
        allModules: List<KSClassDeclaration>,
        sourceDeclarations: MutableList<ComponentDeclaration>,
        templateDeclarations: MutableList<ComponentDeclaration>,
    ) {
        this.ctx = ctx
        this.allModules = allModules
        this.componentDeclarations = ComponentDeclarations(ctx)
        for (decl in sourceDeclarations) {
            this.componentDeclarations.add(decl)
        }
        this.templateDeclarations = templateDeclarations
        this.root = root
        val conditionalRootOverrides = mutableMapOf<Int, DeclarationWithIndex>()
        val rootIndexes = LinkedHashSet<Int>()
        for ((i, maybeRoot) in sourceDeclarations.withIndex()) {
            if (!isRoot(maybeRoot)) {
                continue
            }
            if (maybeRoot.isDefault()) {
                // Only explicitly declared roots can replace the default root.
                val overrides = GraphResolutionHelper.findDependencyDeclarations(ctx, componentDeclarations, DependencyClaim(maybeRoot.type, maybeRoot.tag, ONE_REQUIRED, maybeRoot.source))
                    .filter { !it.declaration.isDefault() }
                val override = overrides.singleOrNull()
                if (override != null && isRoot(override.declaration)) {
                    if (override.declaration.condition == null) {
                        rootIndexes.add(override.index)
                        continue
                    }
                    if (conditionalRootOverrides.containsValue(override)) {
                        throw ProcessingErrorException(
                            "Conditional root overrides more than one default root: ${override.declaration.declarationString()}",
                            override.declaration.source
                        )
                    }
                    conditionalRootOverrides[i] = override
                }
            }
            rootIndexes.add(i)
        }
        this.conditionalRootOverrides = conditionalRootOverrides
        this.rootSet = rootIndexes.map { DeclarationWithIndex(it, sourceDeclarations[it]) }
        this.resolvedComponents = ResolvedComponents()
        this.stack = ArrayDeque()
        for (root in rootSet) {
            stack.push(ResolutionFrame.Root(root.declaration, root.index))
        }
        this.conditionByTag = HashMap()
        this.deferredDependencies = ArrayList()
    }

    private fun isRoot(declaration: ComponentDeclaration): Boolean =
        declaration.source.isAnnotationPresent(CommonClassNames.root) ||
            declaration is ComponentDeclaration.AnnotatedComponent &&
            declaration.classDeclaration.isAnnotationPresent(CommonClassNames.root)

    sealed interface ResolutionFrame {
        data class Root(val declaration: ComponentDeclaration, val declIdx: Int) : ResolutionFrame
        data class Component(
            val declaration: ComponentDeclaration,
            val declIdx: Int,
            val dependenciesToFind: List<DependencyClaim> = ComponentDependencyHelper.parseDependencyClaim(declaration),
            val resolvedDependencies: MutableList<ComponentDependency> = ArrayList(dependenciesToFind.size),
            val currentDependency: Int = 0
        ) : ResolutionFrame
    }

    fun build(): ResolvedGraph {
        if (rootSet.isEmpty()) {
            throw ProcessingErrorException(
                """
                @KoraApp has no root components.

                Fix:
                  - Check that modules with @Root components are plugged-in.
                  - Annotate at least one component or module function with @Root.
                  - Check that root component is visible from this @KoraApp module set.
                """.trimIndent(),
                root
            )
        }
        frame@ while (stack.isNotEmpty()) {
            val frame = stack.removeLast()
            if (frame is ResolutionFrame.Root) {
                val resolved = resolvedComponents.getByDeclarationIndex(frame.declIdx)
                if (resolved != null) {
                    continue
                }
                stack.addLast(ResolutionFrame.Component(frame.declaration, frame.declIdx))
                stack.addAll(findInterceptors(frame.declaration))
                continue
            }
            frame as ResolutionFrame.Component
            val declaration = frame.declaration
            val dependenciesToFind = frame.dependenciesToFind
            val resolvedDependencies = frame.resolvedDependencies
            val overrideCondition = conditionalRootOverrides[frame.declIdx]?.declaration?.condition
            val conditionTag = overrideCondition ?: declaration.condition
            val parent = stack.peekLast() as? ResolutionFrame.Component
            if (conditionTag != null && conditionTag !in conditionByTag &&
                parent?.dependenciesToFind?.getOrNull(parent.currentDependency)?.claimType?.isProxyable() == true &&
                stack.any { it is ResolutionFrame.Component && it.declaration === declaration }
            ) {
                throw ProcessingErrorException(
                    "Circular dependency through @Conditional: ${declaration.declarationString()} requires @Tag($conditionTag) GraphCondition, which depends on it",
                    declaration.source
                )
            }
            if (checkCycle(declaration)) {
                continue
            }
            for (componentCondition in listOfNotNull(declaration.condition, overrideCondition).distinct()) {
                val resolvedCondition = this.conditionByTag[componentCondition]
                if (resolvedCondition == null) {
                    val conditionDeclarations = componentDeclarations.getByType(CommonClassNames.graphCondition)
                        .filter { componentCondition.canonicalName == it.declaration.tag }
                    if (conditionDeclarations.isEmpty()) {
                        throw ProcessingErrorException(
                            """
                            Component condition cannot be resolved:
                              required condition tag: @Tag(${componentCondition}::class)
                              component: ${declaration.declarationString()}

                            Fix:
                              - Add a GraphCondition component with this tag.
                              - Include a module that provides this GraphCondition.
                              - Check that @Conditional uses the intended tag.
                            """.trimIndent(),
                            declaration.source
                        )
                    }
                    if (conditionDeclarations.size > 1) {
                        // candidates are joined after trimIndent, multiline interpolation would break common indent detection
                        val candidates = conditionDeclarations.joinToString("\n") { "  - " + it.declaration.declarationString() }
                        val message = """
                            Multiple GraphCondition components match condition tag:
                              required condition tag: @Tag(${componentCondition}::class)
                              component: ${declaration.declarationString()}

                            Candidates:
                            """.trimIndent() + "\n" + candidates + "\n\n" + """
                            Fix:
                              - Keep only one GraphCondition for this tag.
                              - Use different @Tag(...) values for different conditions.
                            """.trimIndent()
                        throw ProcessingErrorException(message, declaration.source)
                    }
                    val conditionDeclaration = conditionDeclarations.first()
                    val resolvedCondition = this.resolvedComponents.getByDeclaration(conditionDeclaration)
                    if (resolvedCondition == null) {
                        if (stack.any { it is ResolutionFrame.Component && it.declaration === conditionDeclaration.declaration }) {
                            throw ProcessingErrorException(
                                "Circular dependency through @Conditional: ${declaration.declarationString()} requires ${conditionDeclaration.declaration.declarationString()}, which depends on it",
                                declaration.source
                            )
                        }
                        this.addResolveComponentFrame(frame, conditionDeclaration)
                        continue@frame
                    } else {
                        this.conditionByTag[componentCondition] = resolvedCondition
                    }
                }
            }

            dependency@ for (currentDependency in frame.currentDependency until dependenciesToFind.size) {
                val dependencyClaim = dependenciesToFind[currentDependency]
                ctx.kspLogger.info("Resolving ${dependencyClaim.type} for ${declaration.source}")
                if (dependencyClaim.claimType in listOf(ALL, ALL_OF_PROMISE, ALL_OF_VALUE)) {
                    val allOfDependency = processAllOf(frame, currentDependency)
                    if (allOfDependency == null) {
                        continue@frame
                    } else {
                        resolvedDependencies.add(allOfDependency)
                        continue@dependency
                    }
                }
                if (dependencyClaim.claimType == TYPE_REF) {
                    resolvedDependencies.add(ComponentDependency.TypeOfDependency(dependencyClaim))
                    continue@dependency
                }
                if (dependencyClaim.claimType == GRAPH) {
                    resolvedDependencies.add(ComponentDependency.GraphDependency(dependencyClaim));
                    continue@dependency
                }

                val dependencyDeclarations = GraphResolutionHelper.findDependencyDeclarations(ctx, componentDeclarations, dependencyClaim)
                if (!dependencyDeclarations.isEmpty()) {
                    val dependencyDeclaration: DeclarationWithIndex
                    if (dependencyDeclarations.size == 1) {
                        dependencyDeclaration = dependencyDeclarations.first()
                    } else {
                        val nonDefaultComponents = dependencyDeclarations.stream()
                            .filter { !it.declaration.isDefault() }
                            .toList()
                        val fallback = dependencyDeclarations.filter { it.declaration.isDefault() }.singleOrNull()
                            ?.takeIf { dependencyClaim.claimType == ONE_REQUIRED && nonDefaultComponents.isNotEmpty()
                                && nonDefaultComponents.all { candidate -> candidate.declaration.condition != null } }
                        if (nonDefaultComponents.size == 1 && fallback == null) {
                            dependencyDeclaration = nonDefaultComponents.first()
                        } else {
                            val allConditional = nonDefaultComponents.all { it.declaration.condition != null }
                            if (allConditional) {
                                val resolvedConditional = mutableListOf<ResolvedComponent>()
                                val candidates = if (fallback == null) nonDefaultComponents else nonDefaultComponents + fallback
                                for (nonDefaultComponent in candidates) {
                                    val resolved = resolvedComponents.getByDeclaration(nonDefaultComponent)
                                    if (resolved != null) {
                                        resolvedConditional.add(resolved)
                                    } else {
                                        this.addResolveComponentFrame(frame.copy(currentDependency = currentDependency), nonDefaultComponent);
                                        continue@frame
                                    }
                                }
                                resolvedDependencies.add(GraphResolutionHelper.toOneOfDependency(ctx, resolvedConditional, dependencyClaim, fallback != null));
                                continue@dependency;
                            }
                            throw DuplicateDependencyException(ctx.resolver, dependencyClaim, declaration, dependencyDeclarations.stream().map(DeclarationWithIndex::declaration).toList());
                        }
                    }
                    val resolved = resolvedComponents.getByDeclaration(dependencyDeclaration)
                    if (resolved != null) {
                        resolvedDependencies.add(GraphResolutionHelper.toDependency(ctx, resolved, dependencyClaim))
                        continue@dependency
                    } else {
                        this.addResolveComponentFrame(frame.copy(currentDependency = currentDependency), dependencyDeclaration)
                        continue@frame
                    }
                }
                val templates =
                    findDependencyDeclarationsFromTemplate(ctx, declaration, templateDeclarations, dependencyClaim)
                if (templates.isNotEmpty()) {
                    if (templates.size == 1) {
                        val template = templates[0]
                        val idx = componentDeclarations.add(template)
                        this.addResolveComponentFrame(frame.copy(currentDependency = currentDependency), DeclarationWithIndex(idx, template))
                        continue@frame
                    }
                    val results = ArrayList<ResolvedGraph>(templates.size)
                    val resolvedTemplates = ArrayList<ComponentDeclaration>(templates.size)
                    var exception: UnresolvedDependencyException? = null
                    for (template in templates) {
                        val fork = GraphBuilder(this)
                        val idx = fork.componentDeclarations.add(template)
                        fork.addResolveComponentFrame(frame.copy(currentDependency = currentDependency), DeclarationWithIndex(idx, template))
                        try {
                            results.add(fork.build())
                            resolvedTemplates.add(template)
                        } catch (e: UnresolvedDependencyException) {
                            if (exception != null) {
                                exception.addSuppressed(e)
                            } else {
                                exception = e
                            }
                        }
                    }
                    if (results.size == 1) {
                        return results.first()
                    }
                    if (results.size > 1) {
                        throw DuplicateDependencyException(ctx.resolver, dependencyClaim, declaration, resolvedTemplates)
                    }
                    throw exception!!
                }
                val optionalDependency = findOptionalDependency(dependencyClaim)
                if (optionalDependency != null) {
                    resolvedDependencies.add(optionalDependency)
                    continue@dependency
                }
                if (dependencyClaim.type.declaration.qualifiedName!!.asString() == "java.util.Optional") {
                    // todo just add predefined template
                    val optionalDeclaration = ComponentDeclaration.OptionalComponent(dependencyClaim.type, dependencyClaim.tag)
                    val idx = componentDeclarations.add(optionalDeclaration)
                    stack.addLast(frame.copy(currentDependency = currentDependency))
                    val type = dependencyClaim.type.arguments[0].type!!.resolve().makeNullable()
                    val claim = ComponentDependencyHelper.parseClaim(type, dependencyClaim.tag, dependencyClaim.source ?: declaration.source)
                    stack.addLast(
                        ResolutionFrame.Component(
                            optionalDeclaration,
                            idx,
                            listOf(claim)
                        )
                    )
                    continue@frame
                }
                val extension = ctx.extensions.findExtension(ctx.resolver, dependencyClaim.type, dependencyClaim.tag)
                if (extension != null) {
                    val extensionResult = extension()
                    when (extensionResult) {
                        is ExtensionResult.CodeBlockResult -> {
                            val extensionComponent = ComponentDeclaration.fromExtension(extensionResult)
                            if (extensionComponent.isTemplate()) {
                                templateDeclarations.add(extensionComponent)
                            } else {
                                this.componentDeclarations.add(extensionComponent)
                            }
                            stack.addLast(frame.copy(currentDependency = currentDependency))
                            continue@frame
                        }

                        else -> {
                            extensionResult as ExtensionResult.GeneratedResult
                            val extensionComponent = ComponentDeclaration.fromExtension(ctx, extensionResult)
                            if (extensionComponent.isTemplate()) {
                                templateDeclarations.add(extensionComponent)
                            } else {
                                this.componentDeclarations.add(extensionComponent)
                            }
                            stack.addLast(frame.copy(currentDependency = currentDependency))
                            continue@frame
                        }
                    }
                }
                val hints = ctx.dependencyHintProvider.findHints(ctx.resolver, dependencyClaim.type, dependencyClaim.tag)
                val sameTypeDifferentTag = GraphResolutionHelper.findSameTypeDeclarationsWithDifferentTags(ctx, componentDeclarations, dependencyClaim)
                val sameTypeDifferentNullability = GraphResolutionHelper.findSameTypeDeclarationsWithDifferentNullability(componentDeclarations, dependencyClaim)
                throw UnresolvedDependencyException(ctx.resolver, stack, declaration, dependencyClaim, hints, sameTypeDifferentTag, sameTypeDifferentNullability)
            }
            resolvedComponents.add(frame.declIdx, declaration, resolvedDependencies)
        }
        for (deferred in deferredDependencies) {
            val resolved = resolvedComponents.getByDeclarationIndex(deferred.declarationIdx)!!
            val dependency = GraphResolutionHelper.toDependency(ctx, resolved, deferred.claim)
            deferred.dependencies[deferred.position] = if (dependency is ComponentDependency.ValueOfDependency)
                dependency.copy(breaksCycle = true)
            else
                dependency
        }
        for (component in resolvedComponents.components()) {
            for (dependency in component.dependencies) {
                if (dependency is ComponentDependency.AllOfDependency) {
                    val dependencyDeclarations = GraphResolutionHelper.findDependencyDeclarations(ctx, componentDeclarations, dependency.claim)
                    val dependencies = GraphResolutionHelper.findDependenciesForAllOf(ctx, dependency.claim, dependencyDeclarations, resolvedComponents);
                    for (resolvedDependency in dependencies) {
                        if (resolvedDependency.component!!.index > component.index) {
                            throw ProcessingErrorException(
                                """
                                All<T> dependency appeared in graph after the component that requests it.

                                This is an internal graph ordering limitation.

                                Fix:
                                  - Move the component that provides the All<T> item so it is reachable before the requesting component.
                                  - If this graph should be valid, please report this as a Kora bug with the dependency path.
                                """.trimIndent(),
                                resolvedDependency.component!!.declaration.source
                            )
                        }
                    }
                    dependency.addResolved(dependencies);
                }
                if (dependency is ComponentDependency.PromisedProxyParameterDependency) {
                    val componentDeclarations = GraphResolutionHelper.findDependencyDeclarations(ctx, componentDeclarations, dependency.claim)
                    if (componentDeclarations.size != 1) {
                        throw IllegalStateException("Kora internal error: promised proxy dependency expected exactly one target declaration, got ${componentDeclarations.size} for ${dependency.claim}")
                    }
                    val realDependency = resolvedComponents.getByDeclaration(componentDeclarations.first())
                        ?: throw IllegalStateException("Kora internal error: promised proxy declaration was found but is not resolved: ${componentDeclarations.first().declaration.declarationString()}")
                    dependency.realDependency = realDependency
                }
            }
        }

        // we should move conditions as early in graph as possible
        resolvedComponents.processConditions(conditionByTag)
        for ((fallback, override) in conditionalRootOverrides) {
            resolvedComponents.getByDeclarationIndex(fallback)!!.conditionalRootOverride =
                resolvedComponents.getByDeclaration(override)!!
        }

        for (rootDeclaration in rootSet) {
            resolvedComponents.getByDeclaration(rootDeclaration)!!.markRoot()
        }
        // promised proxies and cycle breaking ValueOf/PromiseOf point to components later in the graph, so conditions are propagated until nothing changes
        var conditionsChanged = true
        while (conditionsChanged) {
            conditionsChanged = false
            for (component in resolvedComponents.componentsReversed()) {
                conditionsChanged = component.processCondition() || conditionsChanged
            }
        }

        return ResolvedGraph(root, allModules, resolvedComponents.components().toList(), conditionByTag)
    }

    private fun findOptionalDependency(dependencyClaim: DependencyClaim): ComponentDependency? {
        if (dependencyClaim.claimType == NULLABLE_ONE) {
            return ComponentDependency.NullDependency(dependencyClaim)
        }
        if (dependencyClaim.claimType == NULLABLE_VALUE_OF) {
            return ComponentDependency.NullDependency(dependencyClaim)
        }
        if (dependencyClaim.claimType == NULLABLE_PROMISE_OF) {
            return ComponentDependency.NullDependency(dependencyClaim)
        }
        return null
    }

    private fun processAllOf(componentFrame: ResolutionFrame.Component, currentDependency: Int): ComponentDependency? {
        val dependencyClaim = componentFrame.dependenciesToFind[currentDependency]
        val dependencies = GraphResolutionHelper.findDependencyDeclarations(ctx, componentDeclarations, dependencyClaim)
        val conditionalFallback = dependencyClaim.claimType == ALL && dependencies.size == 2 &&
            dependencies.count { it.declaration.isDefault() } == 1 &&
            dependencies.any { !it.declaration.isDefault() && it.declaration.condition != null } &&
            dependencies.first().declaration.tag == dependencies.last().declaration.tag
        for (dependency in dependencies) {
            if (dependency.declaration.isDefault() && dependencies.size > 1 && !conditionalFallback) {
                // we should not force default component resolving if there are other candidates
                // it may appear later as direct dependency though, but let us just not think about it right now
                continue;
            }

            val resolved = resolvedComponents.getByDeclaration(dependency)
            if (resolved != null) {
                continue
            }
            addResolveComponentFrame(componentFrame.copy(currentDependency = currentDependency), dependency)
            return null
        }
        if (dependencyClaim.claimType == ALL || dependencyClaim.claimType == ALL_OF_VALUE || dependencyClaim.claimType == ALL_OF_PROMISE) {
            return ComponentDependency.AllOfDependency(dependencyClaim)
        }
        throw IllegalStateException("Kora internal error: processAllOf called for non-All dependency claim: $dependencyClaim")
    }

    private fun findInterceptors(declaration: ComponentDeclaration): Sequence<ResolutionFrame.Component> {
        return GraphResolutionHelper.findInterceptorDeclarations(ctx, componentDeclarations, declaration.type)
            .asSequence()
            .filter { declarationWithIndex ->
                resolvedComponents.getByDeclaration(declarationWithIndex) == null && stack.stream().noneMatch { rf -> rf is ResolutionFrame.Component && rf.declIdx == declarationWithIndex.index }
            }
            .map { declarationWithIndex -> ResolutionFrame.Component(declarationWithIndex.declaration, declarationWithIndex.index) }

    }

    private fun addResolveComponentFrame(
        currentFrame: ResolutionFrame.Component,
        declaration: DeclarationWithIndex,
        dependenciesToFind: List<DependencyClaim> = ComponentDependencyHelper.parseDependencyClaim(declaration.declaration)
    ) {
        stack.addLast(currentFrame)
        stack.addLast(
            ResolutionFrame.Component(
                declaration.declaration, declaration.index, dependenciesToFind
            )
        )
        stack.addAll(findInterceptors(declaration.declaration))
    }

    private fun generatePromisedProxy(ctx: ProcessingContext, claimTypeDeclaration: KSClassDeclaration): ComponentDeclaration {
        val resultClassName = claimTypeDeclaration.getOuterClassesAsPrefix() + claimTypeDeclaration.simpleName.asString() + "_PromisedProxy"
        val packageName = claimTypeDeclaration.packageName.asString()
        val alreadyGenerated = ctx.resolver.getClassDeclarationByName("$packageName.$resultClassName")
        if (alreadyGenerated != null) {
            return ComponentDeclaration.PromisedProxyComponent(
                claimTypeDeclaration.asType(listOf()), // some weird behaviour here: asType with empty list returns type with type parameters as type, no other way to get them
                claimTypeDeclaration,
                ClassName(packageName, resultClassName)
            )
        }

        val typeTpr = claimTypeDeclaration.typeParameters.toTypeParameterResolver()
        val typeParameters = claimTypeDeclaration.typeParameters.map { it.toTypeVariableName(typeTpr) }
        val typeName = if (typeParameters.isEmpty()) claimTypeDeclaration.toClassName() else claimTypeDeclaration.toClassName().parameterizedBy(typeParameters)
        val promiseType = CommonClassNames.promiseOf.parameterizedBy(WildcardTypeName.producerOf(typeName))
        val type = TypeSpec.classBuilder(resultClassName)
            .generated(GraphBuilder::class)
            .addProperty("promise", promiseType, KModifier.PRIVATE, KModifier.FINAL)
            .addProperty(PropertySpec.builder("delegate", typeName.copy(true), KModifier.PRIVATE).mutable(true).initializer("null").build())
            .addSuperinterface(CommonClassNames.promisedProxy.parameterizedBy(typeName))
            .addSuperinterface(CommonClassNames.refreshListener)
            .addFunction(
                FunSpec.constructorBuilder()
                    .addParameter("promise", promiseType)
                    .addStatement("this.promise = promise")
                    .build()
            )
            .addFunction(
                FunSpec.builder("graphRefreshed")
                    .addModifiers(KModifier.OVERRIDE)
                    .addStatement("this.delegate = null")
                    .addStatement("this.getDelegate()")
                    .build()
            )
            .addFunction(
                FunSpec.builder("getDelegate")
                    .addModifiers(KModifier.PRIVATE)
                    .returns(typeName)
                    .addCode(
                        CodeBlock.builder()
                            .addStatement("var delegate = this.delegate")
                            .controlFlow("if (delegate == null)") {
                                addStatement("delegate = this.promise.get().get()")
                                addStatement("this.delegate = delegate")
                            }
                            .addStatement("return delegate")
                            .build()
                    )
                    .build()
            )
        for (typeParameter in claimTypeDeclaration.typeParameters) {
            type.addTypeVariable(typeParameter.toTypeVariableName(typeTpr))
        }
        if (claimTypeDeclaration.classKind == ClassKind.INTERFACE) {
            type.addSuperinterface(typeName)
        } else {
            type.superclass(typeName)
        }

        for (fn in claimTypeDeclaration.getAllFunctions()) {
            // a protected member cannot be called on the delegate, so the proxy keeps the inherited implementation
            if (!fn.isOpen() || fn.modifiers.contains(Modifier.PRIVATE) || fn.isProtected()) {
                continue
            }
            if (fn.simpleName.asString() in setOf("equals", "hashCode", "toString")) {
                continue // todo figure out a better way to handle this
            }
            val funTpr = fn.typeParameters.toTypeParameterResolver(typeTpr)
            val method = FunSpec.builder(fn.simpleName.getShortName())
                .addModifiers(KModifier.OVERRIDE)
                .returns(fn.returnType!!.resolve().toTypeName(funTpr))
            if (fn.isSuspend()) {
                method.addModifiers(KModifier.SUSPEND)
            }
            method.addCode("return this.getDelegate().%L(", fn.simpleName.getShortName())
            for ((i, param) in fn.parameters.withIndex()) {
                if (i > 0) {
                    method.addCode(", ")
                }
                method.addCode("%N", param.name!!.getShortName())
                method.addParameter(param.name!!.getShortName(), param.type.toTypeName(funTpr))
            }
            method.addCode(")\n")
            type.addFunction(method.build())
        }
        for (allProperty in claimTypeDeclaration.getAllProperties()) {
            if (allProperty.isProtected()) {
                continue
            }
            val prop = PropertySpec.builder(allProperty.simpleName.asString(), allProperty.type.resolve().toTypeName(), KModifier.OVERRIDE)
                .getter(
                    FunSpec.getterBuilder()
                        .addStatement("return this.getDelegate().%N", allProperty.simpleName.getShortName())
                        .build()
                )
                .build()
            type.addProperty(prop)
        }

        val file = FileSpec.builder(packageName, resultClassName)
            .addType(type.build())
            .build()
        file.writeTo(ctx.codeGenerator, true)

        return ComponentDeclaration.PromisedProxyComponent(
            claimTypeDeclaration.asType(listOf()), // some weird behaviour here: asType with empty list returns type with type parameters as type, no other way to get them
            claimTypeDeclaration,
            ClassName(packageName, resultClassName)
        )
    }

    private fun cycleException(cycleStart: ResolutionFrame.Component, requester: ResolutionFrame.Component, claim: DependencyClaim, note: String, fix: String? = null): CircularDependencyException {
        // frames from the first occurrence of the component up to the requester form the cycle
        val cycle = stack
            .dropWhile { it !== cycleStart }
            .filterIsInstance<ResolutionFrame.Component>()
            .map { it.declaration }
            .plus(cycleStart.declaration)
        return CircularDependencyException(ctx.resolver, cycle, cycleStart.declaration, requester.declaration, claim, note, fix)
    }

    /**
     * A cycle that goes through a ValueOf/PromiseOf dependency does not need a proxy: that dependency is not required to create the component,
     * so the component is resolved with the dependency deferred, and the dependency target is resolved after it.
     */
    private fun breakCycleWithLazyDependency(cycleStart: ResolutionFrame.Component): Boolean {
        val cycle = stack
            .dropWhile { it !== cycleStart }
            .filterIsInstance<ResolutionFrame.Component>()
        for (i in cycle.indices.reversed()) {
            val frame = cycle[i]
            if (frame.currentDependency >= frame.dependenciesToFind.size) {
                continue
            }
            val claim = frame.dependenciesToFind[frame.currentDependency]
            val target = if (i + 1 < cycle.size) cycle[i + 1] else cycleStart
            val isLazy = claim.claimType in setOf(VALUE_OF, NULLABLE_VALUE_OF, PROMISE_OF, NULLABLE_PROMISE_OF)
            if (!isLazy) {
                continue
            }
            // only a claim that resolves to exactly the target is deferred, a one-of over several conditional components is not
            var candidates = GraphResolutionHelper.findDependencyDeclarations(ctx, componentDeclarations, claim)
            if (candidates.size > 1) {
                candidates = candidates.filter { !it.declaration.isDefault() }
            }
            if (candidates.size != 1 || candidates.first().index != target.declIdx) {
                continue
            }
            // frames above the lazy dependency are resolving its target, which is not needed to create the component anymore
            while (stack.peekLast() !== frame) {
                stack.removeLast()
            }
            stack.removeLast()
            deferredDependencies.add(DeferredDependency(frame.resolvedDependencies, frame.resolvedDependencies.size, claim, target.declIdx))
            frame.resolvedDependencies.add(ComponentDependency.NullDependency(claim)) // placeholder until the target is resolved
            stack.addFirst(ResolutionFrame.Root(target.declaration, target.declIdx))
            stack.addLast(frame.copy(currentDependency = frame.currentDependency + 1))
            return true
        }
        return false
    }

    private fun checkCycle(declaration: ComponentDeclaration): Boolean {
        val prevFrame = stack.peekLast()
        if (prevFrame !is ResolutionFrame.Component) {
            return false
        }
        if (prevFrame.dependenciesToFind.isEmpty()) {
            return false
        }
        val dependencyClaim = prevFrame.dependenciesToFind[prevFrame.currentDependency]
        val claimTypeDeclaration = dependencyClaim.type.declaration
        for (frame in stack) {
            if (frame !is ResolutionFrame.Component || frame.declaration !== declaration) {
                continue
            }
            val proxyable = claimTypeDeclaration is KSClassDeclaration
                && (claimTypeDeclaration.classKind == ClassKind.INTERFACE || claimTypeDeclaration.classKind == ClassKind.CLASS && claimTypeDeclaration.isOpen())
                && dependencyClaim.claimType.isProxyable()
            if (!proxyable && breakCycleWithLazyDependency(frame)) {
                return true
            }
            if (claimTypeDeclaration !is KSClassDeclaration) {
                throw cycleException(frame, prevFrame, dependencyClaim, "Dependency type is not a class or interface, so Kora cannot break the cycle with a proxy.")
            }
            if (claimTypeDeclaration.classKind != ClassKind.INTERFACE && !(claimTypeDeclaration.classKind == ClassKind.CLASS && claimTypeDeclaration.isOpen())) {
                throw cycleException(frame, prevFrame, dependencyClaim, "Kora can break a cycle with a proxy only for interface or open class dependency, but ${DependencySourceFormatter.type(dependencyClaim.type)} is final.",
                    "Depend on an interface implemented by ${DependencySourceFormatter.type(dependencyClaim.type.makeNotNullable())} instead of the class itself, or make the class open, so Kora can break the cycle with a proxy.")
            }
            // a promised proxy can only stand in for a single component, so a cycle going through
            // All<T>/TypeRef<T>/Graph can not be broken this way and has to be reported as is
            if (!dependencyClaim.claimType.isProxyable()) {
                throw cycleException(frame, prevFrame, dependencyClaim, "Cycle goes through All<T>, TypeRef<T> or Graph dependency, which cannot be replaced with a proxy.",
                    "Use All<ValueOf<T>> or All<PromiseOf<T>> instead of All<T> to get the components lazily.")
            }
            val proxyDependencyClaim = DependencyClaim(
                dependencyClaim.type, CommonClassNames.promisedProxy.canonicalName, dependencyClaim.claimType, dependencyClaim.source
            )
            val declarations = GraphResolutionHelper.findDependencyDeclarations(ctx, componentDeclarations, proxyDependencyClaim);
            if (declarations.isNotEmpty()) {
                check(declarations.size == 1) {
                    "Kora internal error: promised proxy declaration is ambiguous for $proxyDependencyClaim, declarations: $declarations"
                }
                val decl = declarations.first()
                val resolved = resolvedComponents.getByDeclaration(decl)
                checkNotNull(resolved) {
                    "Kora internal error: promised proxy declaration was found but is not resolved: ${decl.declaration.declarationString()}"
                }
                stack.removeLast()
                prevFrame.resolvedDependencies.add(GraphResolutionHelper.toDependency(ctx, resolved, dependencyClaim))
                stack.addLast(prevFrame.copy(currentDependency = prevFrame.currentDependency + 1))
                return true
            }
            var proxyComponentDeclarations = findDependencyDeclarationsFromTemplate(
                ctx, declaration, templateDeclarations, proxyDependencyClaim
            )
            val declIdx: Int
            val proxyComponentDeclaration: ComponentDeclaration
            if (proxyComponentDeclarations.isEmpty()) {
                val protectedAbstractMember = claimTypeDeclaration.getAllFunctions()
                    .firstOrNull { it.isProtected() && Modifier.ABSTRACT in it.modifiers }?.simpleName
                    ?: claimTypeDeclaration.getAllProperties()
                        .firstOrNull { it.isProtected() && Modifier.ABSTRACT in it.modifiers }?.simpleName
                if (protectedAbstractMember != null) {
                    throw cycleException(
                        frame, prevFrame, dependencyClaim,
                        "Kora cannot generate a cycle-breaking proxy for ${DependencySourceFormatter.type(dependencyClaim.type)} with protected abstract member '${protectedAbstractMember.asString()}'.",
                        "Depend on an interface implemented by the component, or inject the dependency lazily with ValueOf<T> or PromiseOf<T>."
                    )
                }
                val generatedDeclaration = generatePromisedProxy(ctx, claimTypeDeclaration)
                if (generatedDeclaration.isTemplate()) {
                    templateDeclarations.add(generatedDeclaration)
                    proxyComponentDeclarations = findDependencyDeclarationsFromTemplate(
                        ctx, declaration, templateDeclarations, proxyDependencyClaim
                    )
                    check(proxyComponentDeclarations.size == 1) {
                        "Kora internal error: generated promised proxy template expected one declaration, got ${proxyComponentDeclarations.size} for $proxyDependencyClaim"
                    }
                    proxyComponentDeclaration = proxyComponentDeclarations.first()
                    declIdx = this.componentDeclarations.add(proxyComponentDeclaration)
                } else {
                    proxyComponentDeclaration = generatedDeclaration
                    declIdx = this.componentDeclarations.add(generatedDeclaration)
                }
            } else {
                check(proxyComponentDeclarations.size == 1) {
                    "Kora internal error: promised proxy template is ambiguous for $proxyDependencyClaim, declarations: $proxyComponentDeclarations"
                }
                proxyComponentDeclaration = proxyComponentDeclarations.first()
                declIdx = this.componentDeclarations.add(proxyComponentDeclaration)
            }
            resolvedComponents.add(
                declIdx, proxyComponentDeclaration, listOf(
                    ComponentDependency.PromisedProxyParameterDependency(
                        declaration, DependencyClaim(
                            declaration.type,
                            declaration.tag,
                            ONE_REQUIRED,
                            declaration.source
                        )
                    )
                )
            )
            return true
        }
        return false
    }

}
