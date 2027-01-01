package io.koraframework.kora.app.ksp

import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.kora.app.ksp.component.ComponentDependency
import io.koraframework.kora.app.ksp.component.ComponentDependency.*
import io.koraframework.kora.app.ksp.component.DependencyClaim
import io.koraframework.kora.app.ksp.component.DependencyClaim.DependencyClaimType.*
import io.koraframework.kora.app.ksp.component.ResolvedComponent
import io.koraframework.kora.app.ksp.component.ResolvedComponents
import io.koraframework.kora.app.ksp.declaration.ComponentDeclaration
import io.koraframework.kora.app.ksp.declaration.ComponentDeclarations
import io.koraframework.kora.app.ksp.declaration.DeclarationWithIndex


object GraphResolutionHelper {
    fun findDependencyDeclarations(
        ctx: ProcessingContext,
        componentDeclarations: ComponentDeclarations,
        dependencyClaim: DependencyClaim
    ): List<DeclarationWithIndex> {
        val declarations = componentDeclarations.getByType(dependencyClaim.type)
        if (declarations.isEmpty()) {
            return listOf()
        }
        val result = ArrayList<DeclarationWithIndex>()
        for (sourceDeclaration in declarations) {
            if (sourceDeclaration.declaration.isTemplate()) {
                continue
            }
            if (!dependencyClaim.tagMatches(sourceDeclaration.declaration.tag)) {
                continue
            }

            if (dependencyClaim.type.isAssignableFrom(sourceDeclaration.declaration.type) || ctx.serviceTypesHelper.isAssignableToUnwrapped(sourceDeclaration.declaration.type, dependencyClaim.type)) {
                result.add(sourceDeclaration)
            }
        }
        return result
    }

    fun findSameTypeDeclarationsWithDifferentTags(
        ctx: ProcessingContext,
        componentDeclarations: ComponentDeclarations,
        dependencyClaim: DependencyClaim
    ): List<ComponentDeclaration> {
        val declarations = componentDeclarations.getByType(dependencyClaim.type)
        if (declarations.isEmpty()) {
            return listOf()
        }
        val result = ArrayList<ComponentDeclaration>()
        for (sourceDeclaration in declarations) {
            val declaration = sourceDeclaration.declaration
            if (declaration.isTemplate()) {
                continue
            }
            if (dependencyClaim.tagMatches(declaration.tag)) {
                continue
            }

            if (dependencyClaim.type.isAssignableFrom(declaration.type) || ctx.serviceTypesHelper.isAssignableToUnwrapped(declaration.type, dependencyClaim.type)) {
                result.add(declaration)
            }
        }
        return result
    }

    /**
     * Components that would match the claim if not for nullability, e.g. component of type `T?` for dependency `T`
     */
    fun findSameTypeDeclarationsWithDifferentNullability(
        componentDeclarations: ComponentDeclarations,
        dependencyClaim: DependencyClaim
    ): List<ComponentDeclaration> {
        val nullableClaimType = dependencyClaim.type.makeNullable()
        // declarations of nullable non-generic types are indexed by nullable type name, which getByType(KSType) never looks up
        val nullableTypeName = dependencyClaim.type.toTypeName().copy(nullable = true)
        val nullableDeclarations = if (nullableTypeName is ClassName) componentDeclarations.getByType(nullableTypeName) else listOf()
        return (componentDeclarations.getByType(dependencyClaim.type) + nullableDeclarations)
            .map { it.declaration }
            .distinct()
            .filter { !it.isTemplate() && dependencyClaim.tagMatches(it.tag) }
            .filter { !dependencyClaim.type.isAssignableFrom(it.type) && nullableClaimType.isAssignableFrom(it.type) }
    }

    fun toDependency(ctx: ProcessingContext, resolvedComponent: ResolvedComponent, dependencyClaim: DependencyClaim): SingleDependency {
        val isDirectAssignable = dependencyClaim.type.isAssignableFrom(resolvedComponent.type)
        val isWrappedAssignable = ctx.serviceTypesHelper.isAssignableToUnwrapped(resolvedComponent.type, dependencyClaim.type)
        check(isDirectAssignable || isWrappedAssignable) {
            "Kora internal error: resolved component is not assignable to dependency claim. Component=${resolvedComponent.declaration.declarationString()}, claim=$dependencyClaim"
        }

        val targetDependency = if (isWrappedAssignable)
            WrappedTargetDependency(dependencyClaim, resolvedComponent)
        else
            TargetDependency(dependencyClaim, resolvedComponent)

        return when (dependencyClaim.claimType) {
            ONE_REQUIRED, NULLABLE_ONE, NODE_OF -> targetDependency
            PROMISE_OF, NULLABLE_PROMISE_OF -> PromiseOfDependency(dependencyClaim, targetDependency)
            VALUE_OF, NULLABLE_VALUE_OF -> ValueOfDependency(dependencyClaim, targetDependency)
            ALL, ALL_OF_PROMISE, ALL_OF_VALUE, TYPE_REF, GRAPH -> throw IllegalStateException("Kora internal error: unsupported single dependency claim type ${dependencyClaim.claimType} for $dependencyClaim")
        }
    }

    fun toOneOfDependency(ctx: ProcessingContext, resolvedComponents: List<ResolvedComponent>, dependencyClaim: DependencyClaim): ComponentDependency {
        val dependencies = mutableListOf<SingleDependency>()

        for (resolvedComponent in resolvedComponents) {
            dependencies.add(toDependency(ctx, resolvedComponent, dependencyClaim))
        }

        return OneOfDependency(dependencyClaim, dependencies)
    }

    fun findDependencyDeclarationsFromTemplate(
        ctx: ProcessingContext,
        @Suppress("UNUSED_PARAMETER")
        forDeclaration: ComponentDeclaration,
        templateDeclarations: List<ComponentDeclaration>,
        dependencyClaim: DependencyClaim
    ): List<ComponentDeclaration> {
        val result = arrayListOf<ComponentDeclaration>()
        for (template in templateDeclarations) {
            if (!dependencyClaim.tagMatches(template.tag)) {
                continue
            }
            when (template) {
                is ComponentDeclaration.FromModuleComponent -> {
                    val (realReturnType, map) = matchTemplate(ctx, template.method.typeParameters, template, dependencyClaim) ?: continue
                    val realParams = template.methodParameterTypes.map { ComponentTemplateHelper.replace(ctx.resolver, it, map)!! }
                    val realTypeParameters = template.method.typeParameters.map { ComponentTemplateHelper.replace(ctx.resolver, it, map)!! }
                    result.add(
                        ComponentDeclaration.FromModuleComponent(
                            realReturnType,
                            template.module,
                            template.tag,
                            template.method,
                            realParams,
                            realTypeParameters,
                            template.isInterceptor,
                            template.condition
                        )
                    )
                }

                is ComponentDeclaration.AnnotatedComponent -> {
                    val (realReturnType, map) = matchTemplate(ctx, template.classDeclaration.typeParameters, template, dependencyClaim) ?: continue
                    val realParams = template.methodParameterTypes.map { ComponentTemplateHelper.replace(ctx.resolver, it, map)!! }
                    val realTypeParameters = template.classDeclaration.typeParameters.map { ComponentTemplateHelper.replace(ctx.resolver, it, map)!! }
                    result.add(
                        ComponentDeclaration.AnnotatedComponent(
                            realReturnType,
                            template.classDeclaration,
                            template.tag,
                            template.constructor,
                            realParams,
                            realTypeParameters,
                            template.isInterceptor,
                            template.condition
                        )
                    )
                }

                is ComponentDeclaration.PromisedProxyComponent -> {
                    val (realReturnType, _) = matchTemplate(ctx, template.classDeclaration.typeParameters, template, dependencyClaim) ?: continue
                    result.add(template.copy(type = realReturnType))
                }

                is ComponentDeclaration.FromExtensionComponent -> {
                    val sourceMethod = template.source
                    if (sourceMethod !is KSFunctionDeclaration) {
                        continue
                    }

                    val classDeclaration = sourceMethod.returnType!!.resolve().declaration
                    val (realReturnType, map) = matchTemplate(ctx, classDeclaration.typeParameters, template, dependencyClaim) ?: continue
                    val realParams = template.methodParameterTypes.map { ComponentTemplateHelper.replace(ctx.resolver, it, map)!! }
                    result.add(
                        ComponentDeclaration.FromExtensionComponent(
                            realReturnType,
                            sourceMethod,
                            realParams,
                            template.methodParameterTags,
                            template.tag,
                            template.generator
                        )
                    )
                }

                is ComponentDeclaration.OptionalComponent -> throw IllegalStateException("Kora internal error: optional synthetic component cannot be used as a component template: $template")
            }
        }
        if (result.isEmpty()) {
            return result
        }
        if (result.size == 1) {
            return result
        }
        val nonDefault = result.filter { !it.isDefault() }
        if (nonDefault.isNotEmpty()) {
            return nonDefault
        }
        return result
    }

    private fun matchTemplate(
        ctx: ProcessingContext,
        typeParameters: List<KSTypeParameter>,
        template: ComponentDeclaration,
        dependencyClaim: DependencyClaim
    ): Pair<KSType, Map<ComponentTemplateHelper.TypeParameterWrapper, KSType>>? {
        val match = ComponentTemplateHelper.match(ctx, typeParameters, template.type, dependencyClaim.type)
        if (match !is ComponentTemplateHelper.TemplateMatch.Some) {
            return null
        }
        val realReturnType = ComponentTemplateHelper.replace(ctx.resolver, template.type, match.map)!!
        if (!dependencyClaim.type.isAssignableFrom(realReturnType)) {
            return null
        }
        return realReturnType to match.map
    }

    fun findInterceptorDeclarations(ctx: ProcessingContext, sourceDeclarations: ComponentDeclarations, type: KSType): List<DeclarationWithIndex> {
        val result = mutableListOf<DeclarationWithIndex>()
        for (sourceDeclaration in sourceDeclarations.interceptors()) {
            if (sourceDeclaration.declaration.isInterceptor && ctx.serviceTypesHelper.isInterceptorFor(sourceDeclaration.declaration.type, type)) {
                result.add(sourceDeclaration)
            }
        }
        return result
    }


    fun findDependenciesForAllOf(
        ctx: ProcessingContext,
        dependencyClaim: DependencyClaim,
        declarations: List<DeclarationWithIndex>,
        resolvedComponents: ResolvedComponents
    ): List<SingleDependency> {
        val claimType = dependencyClaim.claimType
        val result = mutableListOf<SingleDependency>()
        for (declarationWithIndex in declarations) {
            val declaration = declarationWithIndex.declaration
            if (!dependencyClaim.tagMatches(declaration.tag)) {
                continue
            }
            val component = resolvedComponents.getByDeclaration(declarationWithIndex)
            if (component == null) {
                if (declaration.isDefault()) {
                    // that's fine, default component wasn't directly requested by anyone, so we don't need it
                    continue
                } else {
                    throw IllegalStateException("Kora internal error: non-default All<T> dependency declaration is not resolved: ${declaration.declarationString()}")
                }
            }

            if (dependencyClaim.type.isAssignableFrom(declaration.type)) {
                val targetDependency = TargetDependency(dependencyClaim, component)
                val dependency = when (claimType) {
                    ALL -> targetDependency
                    ALL_OF_PROMISE -> PromiseOfDependency(dependencyClaim, targetDependency)
                    ALL_OF_VALUE -> ValueOfDependency(dependencyClaim, targetDependency)
                    else -> throw IllegalStateException("Kora internal error: unsupported All<T> claim type ${dependencyClaim.claimType} for $dependencyClaim")
                }
                result.add(dependency)
            }

            if (ctx.serviceTypesHelper.isAssignableToUnwrapped(declaration.type, dependencyClaim.type)) {
                val targetDependency = WrappedTargetDependency(dependencyClaim, component)
                val dependency = when (claimType) {
                    ALL -> targetDependency
                    ALL_OF_PROMISE -> PromiseOfDependency(dependencyClaim, targetDependency)
                    ALL_OF_VALUE -> ValueOfDependency(dependencyClaim, targetDependency)
                    else -> throw IllegalStateException("Kora internal error: unsupported wrapped All<T> claim type ${dependencyClaim.claimType} for $dependencyClaim")
                }
                result.add(dependency)
            }
        }
        return result
    }

}
