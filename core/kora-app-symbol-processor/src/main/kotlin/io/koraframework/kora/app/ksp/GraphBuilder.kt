package io.koraframework.kora.app.ksp

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isAbstract
import com.google.devtools.ksp.isConstructor
import com.google.devtools.ksp.isOpen
import com.google.devtools.ksp.isPrivate
import com.google.devtools.ksp.isProtected
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.FunctionKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Origin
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

    constructor(from: GraphBuilder) {
        this.ctx = from.ctx
        this.root = from.root
        this.rootSet = from.rootSet
        this.allModules = from.allModules
        this.componentDeclarations = ComponentDeclarations(from.componentDeclarations)
        this.templateDeclarations = ArrayList(from.templateDeclarations)
        this.resolvedComponents = ResolvedComponents(from.resolvedComponents)
        this.stack = ArrayDeque(from.stack)
        this.conditionByTag = HashMap(from.conditionByTag)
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
        this.rootSet = sourceDeclarations.asSequence().withIndex()
            .filter {
                it.value.source.isAnnotationPresent(CommonClassNames.root) || it.value.let { it is ComponentDeclaration.AnnotatedComponent && it.classDeclaration.isAnnotationPresent(CommonClassNames.root) }
            }
            .map { DeclarationWithIndex(it.index, it.value) }
            .toList()
        this.resolvedComponents = ResolvedComponents()
        this.stack = ArrayDeque()
        for (root in rootSet) {
            stack.push(ResolutionFrame.Root(root.declaration, root.index))
        }
        this.conditionByTag = HashMap()
    }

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
            if (checkCycle(declaration)) {
                continue
            }
            val componentCondition = declaration.condition
            if (componentCondition != null) {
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
                        if (nonDefaultComponents.size == 1) {
                            dependencyDeclaration = nonDefaultComponents.first()
                        } else {
                            val allConditional = nonDefaultComponents.all { it.declaration.condition != null }
                            if (allConditional) {
                                val resolvedConditional = mutableListOf<ResolvedComponent>()
                                for (nonDefaultComponent in nonDefaultComponents) {
                                    val resolved = resolvedComponents.getByDeclaration(nonDefaultComponent)
                                    if (resolved != null) {
                                        resolvedConditional.add(resolved)
                                    } else {
                                        this.addResolveComponentFrame(frame.copy(currentDependency = currentDependency), nonDefaultComponent);
                                        continue@frame
                                    }
                                }
                                resolvedDependencies.add(GraphResolutionHelper.toOneOfDependency(ctx, resolvedConditional, dependencyClaim));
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
        for (component in resolvedComponents.componentsReversed()) {
            component.processCondition()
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
        for (dependency in dependencies) {
            if (dependency.declaration.isDefault() && dependencies.size > 1) {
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
            .addProperty("proxyPromise", promiseType, KModifier.PRIVATE, KModifier.FINAL)
            .addProperty(PropertySpec.builder("proxyDelegate", typeName.copy(true), KModifier.PRIVATE).mutable(true).initializer("null").build())
            .addSuperinterface(CommonClassNames.promisedProxy.parameterizedBy(typeName))
            .addSuperinterface(CommonClassNames.refreshListener)
            .addFunction(
                FunSpec.constructorBuilder()
                    .addParameter("promise", promiseType)
                    .addStatement("this.proxyPromise = promise")
                    .build()
            )
            .addFunction(
                FunSpec.builder("graphRefreshed")
                    .addModifiers(KModifier.OVERRIDE)
                    .addStatement("this.proxyDelegate = null")
                    .addStatement("this.getProxyDelegate()")
                    .build()
            )
            .addFunction(
                FunSpec.builder("getProxyDelegate")
                    .addModifiers(KModifier.PRIVATE)
                    .returns(typeName)
                    .addCode(
                        CodeBlock.builder()
                            .addStatement("var delegate = this.proxyDelegate")
                            .controlFlow("if (delegate == null)") {
                                addStatement("delegate = this.proxyPromise.get().get()")
                                addStatement("this.proxyDelegate = delegate")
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

        val finalFunctions = mutableListOf<KSFunctionDeclaration>()
        val lifecycleFunctions = mutableListOf<KSFunctionDeclaration>()
        for (fn in memberFunctions(claimTypeDeclaration)) {
            if (fn.isProtectedFor(claimTypeDeclaration)) {
                continue
            }
            if (fn.simpleName.asString() in setOf("equals", "hashCode", "toString")) {
                continue // todo figure out a better way to handle this
            }
            if (fn.simpleName.asString() == "graphRefreshed" && fn.parameters.isEmpty()) {
                continue
            }
            if (!fn.isOpen()) {
                finalFunctions.add(fn)
                continue
            }
            val funTpr = fn.typeParameters.toTypeParameterResolver(typeTpr)
            val method = FunSpec.builder(fn.simpleName.getShortName())
                .addModifiers(KModifier.OVERRIDE)
                .addTypeVariables(fn.typeParameters.map { it.toTypeVariableName(funTpr) })
                .returns(fn.returnType!!.resolve().toTypeName(funTpr))
            if (fn.isSuspend()) {
                method.addModifiers(KModifier.SUSPEND)
            }
            if (isLifecycleFunction(claimTypeDeclaration, fn)) {
                lifecycleFunctions.add(fn)
                type.addFunction(method.build())
                continue
            }
            method.addCode("return this.getProxyDelegate().%L(", fn.simpleName.getShortName())
            for ((i, param) in fn.parameters.withIndex()) {
                if (i > 0) {
                    method.addCode(", ")
                }
                if (param.isVararg) {
                    method.addCode("*%N", param.name!!.getShortName())
                    method.addParameter(param.name!!.getShortName(), param.type.toTypeName(funTpr), KModifier.VARARG)
                } else {
                    method.addCode("%N", param.name!!.getShortName())
                    method.addParameter(param.name!!.getShortName(), param.type.toTypeName(funTpr))
                }
            }
            method.addCode(")\n")
            type.addFunction(method.build())
        }
        val claimTypeName = DependencySourceFormatter.type(claimTypeDeclaration.asType(listOf()))
        if (finalFunctions.isNotEmpty()) {
            ctx.kspLogger.warn(
                """
                |Proxy that breaks a dependency cycle does not delegate final functions:
                |  type:      $claimTypeName
                |  functions:${functionList(finalFunctions)}
                |
                |The proxy cannot override a final function, so its call runs on the proxy and not on the component.
                |If init(), release() or close() is among them, the graph calls it on the proxy as well as on the component.
                |
                |Fix:
                |  - Make these functions open.
                |  - Depend on an interface that declares these functions.
                """.trimMargin(),
                claimTypeDeclaration
            )
        }
        if (lifecycleFunctions.isNotEmpty()) {
            ctx.kspLogger.warn(
                """
                |Proxy that breaks a dependency cycle ignores calls to lifecycle functions:
                |  type:      $claimTypeName
                |  functions:${functionList(lifecycleFunctions)}
                |
                |These functions do nothing on the proxy, because the graph itself calls them on the component.
                |A component that got the proxy cannot use them to start or stop this component.
                |
                |Fix:
                |  - Do not call these functions from other components.
                |  - Declare a separate function for the work that other components have to start.
                """.trimMargin(),
                claimTypeDeclaration
            )
        }
        for (allProperty in proxiedProperties(claimTypeDeclaration)) {
            val propertyType = allProperty.type.resolve().toTypeName()
            val prop = PropertySpec.builder(allProperty.simpleName.asString(), propertyType, KModifier.OVERRIDE)
                .getter(
                    FunSpec.getterBuilder()
                        .addStatement("return this.getProxyDelegate().%N", allProperty.simpleName.getShortName())
                        .build()
                )
            if (allProperty.isMutable) {
                prop.mutable(true).setter(
                    FunSpec.setterBuilder()
                        .addParameter("value", propertyType)
                        .addStatement("this.getProxyDelegate().%N = value", allProperty.simpleName.getShortName())
                        .build()
                )
            }
            type.addProperty(prop.build())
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

    /**
     * The graph calls `init()` and `release()` on every component that is a `Lifecycle`. A promised proxy leaves them empty:
     * the graph calls them on the real component as well, and it does not exist yet when the proxy is initialized.
     */
    private fun isLifecycleFunction(declaration: KSClassDeclaration, function: KSFunctionDeclaration) = function.parameters.isEmpty()
        && function.simpleName.asString() in setOf("init", "release")
        && declaration.getAllSuperTypes().any { it.declaration.qualifiedName?.asString() == CommonClassNames.lifecycle.canonicalName }

    /**
     * Properties that can be read on a promised proxy. Java fields are not among them: a field cannot be overridden.
     * The origin is taken from the declaring class, because a property inherited from a parameterized Kotlin type reports a Java origin.
     */
    private fun proxiedProperties(declaration: KSClassDeclaration) = declaration.getAllProperties()
        .filter { !it.isPrivate() && !it.isProtected() && !it.isDeclaredInJava() }

    private fun KSDeclaration.isDeclaredInJava() = this.parentDeclaration?.origin.let { it == Origin.JAVA || it == Origin.JAVA_LIB }

    /**
     * A protected member of a Kotlin class cannot be called on another instance, a protected member of a Java class can be called from its package.
     */
    private fun KSDeclaration.isProtectedFor(type: KSClassDeclaration) = this.isProtected()
        && !(this.isDeclaredInJava() && this.packageName.asString() == type.packageName.asString())

    private fun functionList(functions: List<KSFunctionDeclaration>) = functions.joinToString("") { "\n    - " + DependencySourceFormatter.compactSignature(it) }

    private fun protectedAbstractMember(declaration: KSClassDeclaration) = memberFunctions(declaration)
        .filter { it.simpleName.asString() != "graphRefreshed" || it.parameters.isNotEmpty() }
        .firstOrNull { it.isAbstract && it.isProtectedFor(declaration) }?.simpleName
        ?: declaration.getAllProperties().firstOrNull { it.isProtected() && it.isAbstract() }?.simpleName

    /**
     * Members a promised proxy has to override and cannot, because they are final or have a protected setter.
     */
    private fun notOverridableMembers(declaration: KSClassDeclaration): List<String> {
        val functions = memberFunctions(declaration)
            .filter { it.simpleName.asString() == "graphRefreshed" && it.parameters.isEmpty() && !it.isOpen() }
            .map { DependencySourceFormatter.compactSignature(it) }
        val properties = proxiedProperties(declaration)
            .filter { !it.isOpen() || it.setter?.modifiers?.contains(Modifier.PROTECTED) == true }
        return functions.toList() + properties.map { it.simpleName.asString() }
    }

    /**
     * Members the generator of a promised proxy does not support: member extensions and abstract functions
     * named like the functions of [Any].
     */
    private fun unsupportedMembers(declaration: KSClassDeclaration): List<String> {
        val functions = memberFunctions(declaration)
            .filter { !it.isProtectedFor(declaration) && it.isOpen() }
            .filter { it.extensionReceiver != null || it.isAbstract && it.simpleName.asString() in setOf("equals", "hashCode", "toString") && !it.isDeclaredInJava() }
            .map { DependencySourceFormatter.compactSignature(it) }
        val properties = proxiedProperties(declaration)
            .filter { it.extensionReceiver != null }
            .map { it.simpleName.asString() }
        return (functions + properties).toList()
    }

    private fun memberFunctions(declaration: KSClassDeclaration) = declaration.getAllFunctions()
        .filter { it.functionKind == FunctionKind.MEMBER && !it.isConstructor() && !it.isPrivate() }

    private fun cycleException(cycleStart: ResolutionFrame.Component, requester: ResolutionFrame.Component, claim: DependencyClaim, note: String, fix: String? = null): CircularDependencyException {
        // frames from the first occurrence of the component up to the requester form the cycle
        val cycle = stack
            .dropWhile { it !== cycleStart }
            .filterIsInstance<ResolutionFrame.Component>()
            .map { it.declaration }
            .plus(cycleStart.declaration)
        return CircularDependencyException(ctx.resolver, cycle, cycleStart.declaration, requester.declaration, claim, note, fix)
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
            val type = DependencySourceFormatter.type(dependencyClaim.type.makeNotNullable())
            if (claimTypeDeclaration.classKind == ClassKind.CLASS) {
                val hasNoArgConstructor = claimTypeDeclaration.getConstructors().any { c -> !c.isPrivate() && c.parameters.all { it.hasDefault || it.isVararg } }
                if (!hasNoArgConstructor) {
                    throw cycleException(frame, prevFrame, dependencyClaim, "Kora can break a cycle with a proxy of a class only if the class has a non-private constructor callable without arguments, but $type has none.",
                        "Depend on an interface implemented by $type instead of the class itself, or add a non-private constructor callable without arguments to it, so Kora can break the cycle with a proxy.")
                }
            }
            val protectedAbstractMember = protectedAbstractMember(claimTypeDeclaration)
            if (protectedAbstractMember != null) {
                throw cycleException(
                    frame, prevFrame, dependencyClaim,
                    "Kora cannot generate a cycle-breaking proxy for ${DependencySourceFormatter.type(dependencyClaim.type)} with protected abstract member '${protectedAbstractMember.asString()}'.",
                    "Depend on an interface implemented by the component, or inject the dependency lazily with ValueOf<T> or PromiseOf<T>."
                )
            }
            val notOverridable = notOverridableMembers(claimTypeDeclaration)
            if (notOverridable.isNotEmpty()) {
                throw cycleException(frame, prevFrame, dependencyClaim, "Kora can break a cycle with a proxy only if the proxy can override all properties and graphRefreshed(), but in $type it cannot override: ${notOverridable.joinToString(", ")}.",
                    "Depend on another interface implemented by the component instead of $type, or make these members open and public, so Kora can break the cycle with a proxy.")
            }
            val unsupported = unsupportedMembers(claimTypeDeclaration)
            if (unsupported.isNotEmpty()) {
                throw cycleException(frame, prevFrame, dependencyClaim, "Kora can break a cycle with a proxy, but the proxy does not support member extensions and abstract functions named equals, hashCode or toString, and $type has: ${unsupported.joinToString(", ")}.",
                    "Depend on another interface implemented by the component instead of $type, or rename these functions and declare extensions outside of the type, so Kora can break the cycle with a proxy.")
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
