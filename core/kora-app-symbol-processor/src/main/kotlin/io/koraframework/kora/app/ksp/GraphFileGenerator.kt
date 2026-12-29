package io.koraframework.kora.app.ksp

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import io.koraframework.ksp.common.KspCommonUtils.isEffectivelyInternal
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.kora.app.ksp.component.ComponentDependency
import io.koraframework.kora.app.ksp.component.DependencyClaim
import io.koraframework.kora.app.ksp.component.ResolvedComponent
import io.koraframework.kora.app.ksp.declaration.ComponentDeclaration
import io.koraframework.kora.app.ksp.declaration.ModuleDeclaration
import io.koraframework.kora.app.ksp.interceptor.ComponentInterceptors
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.exception.ProcessingErrorException
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.generated
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.util.*
import java.util.function.Supplier


class GraphFileGenerator(
    val ctx: ProcessingContext,
    val declaration: KSClassDeclaration,
    val allModules: List<KSClassDeclaration>,
    val interceptors: ComponentInterceptors,
    val components: List<ResolvedComponent>,
    val conditions: Map<ClassName, ResolvedComponent>
) {

    fun generate(): FileSpec {
        val packageName = declaration.packageName.asString()
        val graphName = "${declaration.simpleName.asString()}Graph"
        val graphTypeName = ClassName(packageName, graphName)

        val fileSpec = FileSpec.builder(
            packageName = packageName,
            fileName = graphName
        )

        val implClass = ClassName(packageName, "\$${declaration.simpleName.asString()}Impl")
        val supplierSuperInterface = Supplier::class.asClassName().parameterizedBy(CommonClassNames.applicationGraphDraw)
        val classBuilder = TypeSpec.classBuilder(graphName)
            .generated(KoraAppProcessor::class)
            .addSuperinterface(supplierSuperInterface)
            .addFunction(
                FunSpec.builder("get")
                    .addModifiers(KModifier.OVERRIDE)
                    .returns(CommonClassNames.applicationGraphDraw)
                    .addStatement("return graphDraw")
                    .build()
            )

        val companion = TypeSpec.companionObjectBuilder()
            .generated(KoraAppProcessor::class)
            .addProperty("graphDraw", CommonClassNames.applicationGraphDraw)

        var currentClass: TypeSpec.Builder? = null
        var currentConstructor: FunSpec.Builder? = null
        var holders = 0

        for ((i, component) in components.withIndex()) {
            val componentNumber = i % KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS
            if (componentNumber == 0) {
                if (currentClass != null) {
                    currentClass.primaryConstructor(currentConstructor!!.build())
                    classBuilder.addType(currentClass.build())
                    val prevNumber = i / KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS - 1
                    companion.addProperty("holder$prevNumber", graphTypeName.nestedClass("ComponentHolder$prevNumber"))
                }
                holders++
                val className = graphTypeName.nestedClass("ComponentHolder" + i / KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS)
                currentClass = TypeSpec.classBuilder(className)
                    .generated(KoraAppProcessor::class)
                currentConstructor = FunSpec.constructorBuilder()
                    .addParameter("graphDraw", CommonClassNames.applicationGraphDraw)
                    .addParameter("impl", implClass)
                    .addStatement("val self = %T", graphTypeName)
                    .addStatement("val map = %T<%T, %T>()", HashMap::class.asClassName(), String::class.asClassName(), Type::class.asClassName())
                    .controlFlow("for (field in %T::class.java.declaredFields)", className) {
                        controlFlow("if (!field.name.startsWith(%S))", "component") { addStatement("continue") }
                        addStatement("map[field.name] = (field.genericType as %T).actualTypeArguments[0]", ParameterizedType::class.asClassName())
                    }
                for (j in 0 until i / KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS) {
                    currentConstructor.addParameter("ComponentHolder$j", graphTypeName.nestedClass("ComponentHolder$j"))
                }
            }

            val propertyType = component.type.toTypeName()

            val property = PropertySpec.builder(component.fieldName, CommonClassNames.node.parameterizedBy(propertyType))
            if (component.type.exposesInternalType()) property.addModifiers(KModifier.INTERNAL)
            currentClass!!.addProperty(property.build())
            val statement = this.generateComponentStatement(component)
            currentConstructor!!.addCode(statement).addCode("\n")
        }
        if (components.size > 0) {
            var lastComponentNumber = components.size / KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS
            if (components.size % KoraAppProcessor.COMPONENTS_PER_HOLDER_CLASS == 0) {
                lastComponentNumber--
            }
            currentClass!!.addFunction(currentConstructor!!.build())
            classBuilder.addType(currentClass.build())
            companion.addProperty("holder$lastComponentNumber", graphTypeName.nestedClass("ComponentHolder$lastComponentNumber"))
        }


        val initBlock = CodeBlock.builder()
            .addStatement("val self = %T", graphTypeName)
            .addStatement("val impl = %T()", implClass)
            .addStatement("graphDraw =  %T(%T::class.java)", CommonClassNames.applicationGraphDraw, declaration.toClassName())
        for (i in 0 until holders) {
            initBlock.add("%N = %T(graphDraw, impl", "holder$i", graphTypeName.nestedClass("ComponentHolder$i"))
            for (j in 0 until i) {
                initBlock.add(", holder$j")
            }
            initBlock.add(")\n")
        }

        for (component in components) {
            component.conditionalRootOverride?.let {
                initBlock.addStatement("graphDraw.addExclusiveRootPair(%L, %L)", component.nodeRef("_"), it.nodeRef("_"))
            }
        }

        val selectionGroups = mutableListOf<Set<ResolvedComponent>>()
        for (component in components) {
            for (dependency in component.dependencies) {
                if (dependency is ComponentDependency.OneOfDependency &&
                    dependency.claim.claimType == DependencyClaim.DependencyClaimType.ONE_REQUIRED &&
                    dependency.dependencies.size > 1
                ) {
                    val members = dependency.dependencies.map { requireNotNull(it.component) }
                    val group = members.toSet()
                    if (selectionGroups.any { it != group && it.any(group::contains) }) {
                        throw ProcessingErrorException("Overlapping required conditional candidate sets for ${dependency.claim}", component.declaration.source)
                    }
                    selectionGroups.add(group)
                    val prerequisites = members.toMutableSet()
                    prerequisites.add(component)

                    val candidates = CodeBlock.builder()
                    val requirements = CodeBlock.builder().add("mapOf(")
                    var separator = ""
                    members.forEachIndexed { index, member ->
                        if (index > 0) candidates.add(", ")
                        candidates.add("%L", member.nodeRef("_"))
                        val consumers = components.filter { consumer ->
                            consumer.dependencies.any { dep ->
                                dep is ComponentDependency.SingleDependency &&
                                    dep.claim.claimType == DependencyClaim.DependencyClaimType.ONE_REQUIRED &&
                                    dep.component === member
                            }
                        }
                        prerequisites.addAll(consumers)
                        if (consumers.isNotEmpty()) {
                            requirements.add("%L%L to listOf(", separator, member.nodeRef("_"))
                            consumers.forEachIndexed { consumerIndex, consumer ->
                                if (consumerIndex > 0) requirements.add(", ")
                                requirements.add("%L", consumer.nodeRef("_"))
                            }
                            requirements.add(")")
                            separator = ", "
                        }
                    }
                    validateSelectionConditions(group, prerequisites, component)
                    initBlock.addStatement("graphDraw.addRequiredSelection(listOf(%L), %L, %L, %L)",
                        candidates.build(), dependency.hasFallback, component.nodeRef("_"), requirements.add(")").build())
                }
            }
        }

        if (selectionGroups.isNotEmpty() || components.any { it.conditionalRootOverride != null }) {
            fun references(nodes: Collection<ResolvedComponent>): CodeBlock {
                val result = CodeBlock.builder()
                nodes.forEachIndexed { index, node ->
                    if (index > 0) result.add(", ")
                    result.add("%L", node.nodeRef("_"))
                }
                return result.build()
            }
            initBlock.addStatement("graphDraw.setActivationRoots(listOf(%L), listOf(%L))",
                references(components.filter { it.isRoot }), references(components.filter { it in conditions.values }))
            for (component in components) {
                val activationDependencies = linkedSetOf<ResolvedComponent>()
                for (dependency in component.dependencies) {
                    when (dependency) {
                        is ComponentDependency.SingleDependency -> dependency.component?.let(activationDependencies::add)
                        is ComponentDependency.PromisedProxyParameterDependency -> activationDependencies.add(dependency.realDependency)
                        is ComponentDependency.AllOfDependency -> dependency.resolvedDependencies.mapNotNullTo(activationDependencies) { it.component }
                        is ComponentDependency.OneOfDependency -> dependency.dependencies.mapNotNullTo(activationDependencies) { it.component }
                        else -> {}
                    }
                }
                if (activationDependencies.isNotEmpty()) {
                    initBlock.addStatement("graphDraw.addActivationDependencies(%L, listOf(%L))", component.nodeRef("_"), references(activationDependencies))
                }
            }
        }

        val supplierMethodBuilder = FunSpec.builder("graph")
            .returns(CommonClassNames.applicationGraphDraw)
            .addCode("\nreturn graphDraw\n", declaration.simpleName.asString() + "Graph")
        return fileSpec.addType(
            classBuilder
                .addType(companion.addInitializerBlock(initBlock.build()).addFunction(supplierMethodBuilder.build()).build())
                .addFunction(supplierMethodBuilder.build())
                .build()
        ).build()
    }


    private fun KSType.exposesInternalType(): Boolean =
        declaration.isEffectivelyInternal() ||
            arguments.any { it.type?.resolve()?.exposesInternalType() == true } ||
            (declaration as? KSTypeAlias)?.type?.resolve()?.exposesInternalType() == true

    private fun parentCondition(component: ResolvedComponent): CodeBlock {
        if (component.getParentConditions().size == 1) {
            val conditionComponent = conditions[component.getParentConditions().first()]!!
            return CodeBlock.of("it.condition(%L)", conditionComponent.nodeRef("_"))
        } else {
            val b = CodeBlock.builder()
            b.add("%T.or(", CommonClassNames.graphCondition)
            for ((i, condition) in component.getParentConditions().withIndex()) {
                if (i > 0) {
                    b.add(", ")
                }
                val conditionComponent = conditions[condition]!!
                b.add("it.condition(%L)", conditionComponent.nodeRef("_"))
            }
            b.add(")")
            return b.build()
        }
    }

    private fun validateSelectionConditions(
        members: Set<ResolvedComponent>,
        prerequisites: Set<ResolvedComponent>,
        consumer: ResolvedComponent
    ) {
        val pending = ArrayDeque<ResolvedComponent>()
        val visited = mutableSetOf<ResolvedComponent>()
        prerequisites.forEach { addConditionDependencies(it, pending) }
        while (pending.isNotEmpty()) {
            val component = pending.removeFirst()
            if (component in members) {
                throw ProcessingErrorException(
                    "Circular conditional selection: a condition for ${consumer.declaration.declarationString()} depends on candidate ${component.declaration.declarationString()}",
                    consumer.declaration.source
                )
            }
            if (!visited.add(component)) continue
            addConditionDependencies(component, pending)
            for (dependency in component.dependencies) {
                when (dependency) {
                    is ComponentDependency.TargetDependency -> if (dependency.claim.claimType != DependencyClaim.DependencyClaimType.NODE_OF) pending.add(dependency.component)
                    is ComponentDependency.WrappedTargetDependency -> pending.add(dependency.component)
                    is ComponentDependency.AllOfDependency -> if (dependency.claim.claimType == DependencyClaim.DependencyClaimType.ALL) {
                        dependency.resolvedDependencies.mapNotNullTo(pending) { it.component }
                    }
                    is ComponentDependency.OneOfDependency -> if (dependency.claim.claimType == DependencyClaim.DependencyClaimType.ONE_REQUIRED) {
                        dependency.dependencies.mapNotNullTo(pending) { it.component }
                    }
                    else -> {}
                }
            }
        }
    }

    private fun addConditionDependencies(component: ResolvedComponent, pending: Deque<ResolvedComponent>) {
        component.declaration.condition?.let { pending.add(conditions.getValue(it)) }
        component.conditionalRootOverride?.declaration?.condition?.let { pending.add(conditions.getValue(it)) }
        component.getParentConditions().forEach { pending.add(conditions.getValue(it)) }
    }

    private fun generateComponentStatement(component: ResolvedComponent): CodeBlock {
        val statement = CodeBlock.builder()
        val declaration = component.declaration
        val componentHolder = component.holderName
        val componentField = component.fieldName

        statement.add("%N = graphDraw.addNode(map[%S], ", componentField, component.fieldName)
        statement.indent().add("\n")
        if (component.tag == null) {
            statement.add("null,\n")
        } else {
            statement.add("%L::class.java,\n", component.tag)
        }

        val ownCondition = component.declaration.condition
        val condition = CodeBlock.builder()
        val override = component.conditionalRootOverride
        if (override != null) {
            val overrideCondition = conditions.getValue(override.declaration.condition!!)
            condition.add("if (it.condition(%L).eval() is %T.ConditionResult.Matched) %T.ConditionResult.failed(%S) else ",
                overrideCondition.nodeRef("_"), CommonClassNames.graphCondition, CommonClassNames.graphCondition,
                "The conditional root override is active")
        }
        if (component.getParentConditions().isEmpty() && ownCondition == null) {
            if (override == null) {
                statement.add("null,\n")
            } else {
                condition.add("%T.ConditionResult.matched(%S)", CommonClassNames.graphCondition, "The conditional root override is inactive")
                statement.add("{ %L },\n", condition.build())
            }
        } else {
            if (component.getParentConditions().isEmpty()) {
                condition.add("it.condition(%L).eval()", conditions.getValue(ownCondition!!).nodeRef("_"))
            } else if (ownCondition == null) {
                condition.add("%L.eval()", parentCondition(component))
            } else {
                condition.add("%T.and(%L, it.condition(%L)).eval()", CommonClassNames.graphCondition,
                    parentCondition(component), conditions.getValue(ownCondition).nodeRef("_"))
            }
            statement.add("{ %L },\n", condition.build())
        }

        val createDependencies = getCreateDependencies(componentHolder, component)
        statement.add("%L,\n", createDependencies)

        val refreshDependencies = getRefreshDependencies(componentHolder, component)
        statement.add("%L,\n", refreshDependencies)

        statement.add("listOf(")
        for ((i, interceptor) in interceptors.interceptorsFor(declaration).withIndex()) {
            if (i > 0) {
                statement.add(", ")
            }
            statement.add("%L", interceptor.component.nodeRef(componentHolder))
        }
        statement.add("),\n")


        statement.add("{ ")
        val dependenciesCode = this.getDependenciesCode(component)

        when (declaration) {
            is ComponentDeclaration.AnnotatedComponent -> {
                statement.add("%T", declaration.classDeclaration.toClassName())
                if (declaration.typeVariables.isNotEmpty()) {
                    statement.add("<")
                    for ((i, tv) in declaration.typeVariables.withIndex()) {
                        if (i > 0) {
                            statement.add(", ")
                        }
                        statement.add("%L", tv.type!!.toTypeName())
                    }
                    statement.add(">")
                }
                statement.add("(%L)", dependenciesCode)
            }

            is ComponentDeclaration.FromModuleComponent -> {
                val methodDependenciesCode: CodeBlock
                when (val module = declaration.module) {
                    is ModuleDeclaration.AnnotatedModule -> {
                        methodDependenciesCode = dependenciesCode
                        statement.add("impl.module%L.", allModules.indexOf(module.element))
                    }

                    is ModuleDeclaration.FactoryModule -> {
                        methodDependenciesCode = getDependenciesCode(component, 1)
                        statement.add("%L.", component.dependencies.first().write(ctx))
                    }

                    is ModuleDeclaration.ClassModule -> {
                        methodDependenciesCode = getDependenciesCode(component, 1)
                        statement.add("%L.", component.dependencies.first().write(ctx))
                    }

                    else -> {
                        methodDependenciesCode = dependenciesCode
                        statement.add("impl.")
                    }
                }
                statement.add("%N", declaration.method.simpleName.asString())
                if (declaration.typeVariables.isNotEmpty()) {
                    statement.add("<")
                    for ((i, tv) in declaration.typeVariables.withIndex()) {
                        if (i > 0) {
                            statement.add(", ")
                        }
                        statement.add("%L", tv.type!!.toTypeName())
                    }
                    statement.add(">")
                }
                statement.add("(%L)", methodDependenciesCode)
            }

            is ComponentDeclaration.FromExtensionComponent -> {
                statement.add(declaration.generator(dependenciesCode))
            }

            is ComponentDeclaration.PromisedProxyComponent -> {
                statement.add("%T(%L)", declaration.className, dependenciesCode)
            }

            is ComponentDeclaration.OptionalComponent -> {
                statement.add("%T.ofNullable(%L)", Optional::class.asClassName(), dependenciesCode)
            }
        }
        statement.add(" }\n")
        return statement.unindent().add(")\n").build()
    }

    private fun getCreateDependencies(componentHolder: String, component: ResolvedComponent): CodeBlock {
        val result = mutableListOf<ResolvedComponent>()
        component.conditionalRootOverride?.let { result.add(conditions.getValue(it.declaration.condition!!)) }
        if (component.declaration.condition != null) {
            val condition = this.conditions[component.declaration.condition]!!
            result.add(condition);
        }
        for (parentConditionTag in component.getParentConditions()) {
            val condition = this.conditions[parentConditionTag]!!
            result.add(condition);
        }

        for (dependency in component.dependencies) {
            when (dependency) {
                is ComponentDependency.NullDependency, is ComponentDependency.PromisedProxyParameterDependency -> {}
                is ComponentDependency.TypeOfDependency -> {}
                is ComponentDependency.SingleDependency -> {
                    when (dependency) {
                        is ComponentDependency.PromiseOfDependency -> {}
                        is ComponentDependency.TargetDependency -> result.add(dependency.component)
                        // a ValueOf that breaks a dependency cycle points to a component created later, it is not needed to create this one
                        is ComponentDependency.ValueOfDependency -> if (!dependency.breaksCycle) result.add(dependency.component)
                        is ComponentDependency.WrappedTargetDependency -> result.add(dependency.component)
                    }
                }

                is ComponentDependency.AllOfDependency -> {
                    if (dependency.claim.claimType !== DependencyClaim.DependencyClaimType.ALL_OF_PROMISE) {
                        for (resolvedComponent in dependency.resolvedDependencies) {
                            resolvedComponent.component?.let { result.add(it) }
                        }
                    }
                }

                is ComponentDependency.OneOfDependency -> {
                    for (singleDependency in dependency.dependencies) {
                        when (singleDependency) {
                            is ComponentDependency.PromiseOfDependency -> {}
                            is ComponentDependency.TargetDependency -> result.add(singleDependency.component)
                            is ComponentDependency.ValueOfDependency -> result.add(singleDependency.component)
                            is ComponentDependency.WrappedTargetDependency -> result.add(singleDependency.component)
                            is ComponentDependency.NullDependency -> throw IllegalStateException("Kora internal error: OneOf<T> dependency unexpectedly contains a NullDependency while collecting initialization dependencies: ${dependency.claim}")
                        }
                    }

                }

                is ComponentDependency.GraphDependency -> {}
            }
        }
        val b = CodeBlock.builder()
        b.add("%M(", MemberName("kotlin.collections", "listOf"))
        for (i in result.indices) {
            if (i > 0) {
                b.add(", ")
            }
            b.add("%L", result[i].nodeRef(componentHolder))
        }
        b.add(")")
        return b.build()
    }


    private fun getRefreshDependencies(
        componentHolder: String,
        component: ResolvedComponent
    ): CodeBlock {
        val result = mutableListOf<ResolvedComponent>()
        component.conditionalRootOverride?.let { result.add(conditions.getValue(it.declaration.condition!!)) }
        if (component.declaration.condition != null) {
            val condition = this.conditions[component.declaration.condition]!!
            result.add(condition);
        }
        for (parentConditionTag in component.getParentConditions()) {
            val condition = this.conditions[parentConditionTag]!!
            result.add(condition);
        }

        for (dependency in component.dependencies) {
            when (dependency) {
                is ComponentDependency.NullDependency, is ComponentDependency.PromisedProxyParameterDependency, is ComponentDependency.TypeOfDependency -> {}
                is ComponentDependency.SingleDependency -> {
                    when (dependency) {
                        is ComponentDependency.TargetDependency -> result.add(dependency.component)
                        is ComponentDependency.WrappedTargetDependency -> result.add(dependency.component)
                        is ComponentDependency.PromiseOfDependency, is ComponentDependency.ValueOfDependency -> {
                            if (dependency.claim.claimType == DependencyClaim.DependencyClaimType.NULLABLE_VALUE_OF ||
                                dependency.claim.claimType == DependencyClaim.DependencyClaimType.NULLABLE_PROMISE_OF
                            ) {
                                val target = requireNotNull(dependency.component)
                                target.declaration.condition?.let { result.add(this.conditions.getValue(it)) }
                                for (tag in target.getParentConditions()) {
                                    result.add(this.conditions.getValue(tag))
                                }
                            }
                        }
                    }
                }

                is ComponentDependency.AllOfDependency -> {
                    if (dependency.claim.claimType === DependencyClaim.DependencyClaimType.ALL) {
                        for (dependencyComponent in dependency.resolvedDependencies) {
                            dependencyComponent.component?.let { result.add(it) }
                        }
                    }
                }

                is ComponentDependency.OneOfDependency -> {
                    for (singleDependency in dependency.dependencies) {
                        when (singleDependency) {
                            is ComponentDependency.PromiseOfDependency -> {}
                            is ComponentDependency.TargetDependency -> result.add(singleDependency.component)
                            is ComponentDependency.ValueOfDependency -> result.add(singleDependency.component)
                            is ComponentDependency.WrappedTargetDependency -> result.add(singleDependency.component)
                            else -> throw IllegalStateException("Kora internal error: OneOf<T> dependency unexpectedly contains unsupported dependency while collecting refresh dependencies: $singleDependency")
                        }
                    }
                }
                is ComponentDependency.GraphDependency -> {}
            }
        }
        val b = CodeBlock.builder()
        b.add("%M(", MemberName("kotlin.collections", "listOf"))
        for (i in result.indices) {
            if (i > 0) {
                b.add(", ")
            }
            b.add("%L", result[i].nodeRef(componentHolder))
        }
        b.add(")")
        return b.build()
    }


    private fun getDependenciesCode(component: ResolvedComponent, startIndex: Int = 0): CodeBlock {
        val deps = component.dependencies.drop(startIndex)
        if (deps.isEmpty()) {
            return CodeBlock.of("")
        }
        val block = CodeBlock.builder().indent().add("\n")
        for ((i, dependency) in deps.withIndex()) {
            if (i > 0) {
                block.add(",\n")
            }
            block.add(dependency.write(ctx))
        }
        block.unindent().add("\n")
        return block.build()
    }

}
