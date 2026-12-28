package io.koraframework.kora.app.ksp

import com.squareup.kotlinpoet.ClassName
import io.koraframework.kora.app.ksp.component.ComponentDependency
import io.koraframework.kora.app.ksp.component.DependencyClaim
import io.koraframework.kora.app.ksp.component.ResolvedComponent
import io.koraframework.kora.app.ksp.exception.CircularDependencyException
import io.koraframework.kora.app.ksp.interceptor.ComponentInterceptors
import java.util.Collections

/**
 * Order of components in which every component comes after everything it uses, including the items of its `All<T>` collections.
 * An item of a collection may be resolved after the component that requests the collection, every other used component is resolved before its user.
 * Conditions come first, because a component also depends on the conditions of the components that use it.
 */
internal class DependencyOrder private constructor(
    private val ctx: ProcessingContext,
    components: List<ResolvedComponent>,
    private val conditionByTag: Map<ClassName, ResolvedComponent>
) {
    private val interceptors = ComponentInterceptors.parseInterceptors(ctx, components)
    private val ordered = LinkedHashSet<ResolvedComponent>()
    private val path = LinkedHashMap<ResolvedComponent, Iterator<ResolvedComponent>>()

    companion object {
        /**
         * @throws CircularDependencyException when an item of a collection uses the component that requests the collection
         */
        fun order(ctx: ProcessingContext, components: List<ResolvedComponent>, conditionByTag: Map<ClassName, ResolvedComponent>): Collection<ResolvedComponent> {
            val order = DependencyOrder(ctx, components, conditionByTag)
            conditionByTag.values.forEach(order::add)
            components.forEach(order::add)
            return order.ordered
        }

        /**
         * Items that have to come before the component that requests the collection.
         * Only a collection of `PromiseOf<T>` may contain the component that requests it.
         */
        fun itemsBefore(component: ResolvedComponent, allOf: ComponentDependency.AllOfDependency): List<ResolvedComponent> = allOf.resolvedDependencies
            .mapNotNull { it.component }
            .filter { it !== component || allOf.claim.claimType != DependencyClaim.DependencyClaimType.ALL_OF_PROMISE }
    }

    private fun add(component: ResolvedComponent) {
        if (component in ordered) {
            return
        }
        path[component] = usedBy(component)
        while (path.isNotEmpty()) {
            val (current, remaining) = path.lastEntry()
            if (!remaining.hasNext()) {
                path.remove(current)
                ordered.add(current)
                continue
            }
            val used = remaining.next()
            if (used in ordered) {
                continue
            }
            if (used in path) {
                throw cycleException(used)
            }
            path[used] = usedBy(used)
        }
    }

    private fun usedBy(component: ResolvedComponent): Iterator<ResolvedComponent> {
        val condition = listOfNotNull(component.declaration.condition?.let { conditionByTag[it] })
        val componentInterceptors = interceptors.interceptorsFor(component.declaration).map { it.component }
        val dependencies = component.dependencies.flatMap { singleDependencies(it) }
        val resolvedBefore = (condition + componentInterceptors + dependencies).filter { it.index < component.index }
        val items = allOfDependencies(component).flatMap { itemsBefore(component, it) }
        return (resolvedBefore + items).iterator()
    }

    private fun singleDependencies(dependency: ComponentDependency): List<ResolvedComponent> = when (dependency) {
        is ComponentDependency.SingleDependency -> listOfNotNull(dependency.component)
        is ComponentDependency.OneOfDependency -> dependency.dependencies.mapNotNull { it.component }
        is ComponentDependency.AllOfDependency,
        is ComponentDependency.TypeOfDependency,
        is ComponentDependency.GraphDependency,
        is ComponentDependency.PromisedProxyParameterDependency -> listOf()
    }

    private fun allOfDependencies(component: ResolvedComponent) = component.dependencies.filterIsInstance<ComponentDependency.AllOfDependency>()

    private fun cycleException(cycleStart: ResolvedComponent): CircularDependencyException {
        val cycle = path.keys.dropWhile { it !== cycleStart }.toMutableList()
        while (cycle.first().index < cycle.last().index) {
            Collections.rotate(cycle, 1)
        }
        val item = cycle.first()
        val requester = cycle.last()
        val claim = allOfDependencies(requester)
            .first { allOf -> itemsBefore(requester, allOf).any { it === item } }
            .claim
        return CircularDependencyException.ofCollectionItem(ctx.resolver, cycle.plus(item).map { it.declaration }, claim)
    }
}
