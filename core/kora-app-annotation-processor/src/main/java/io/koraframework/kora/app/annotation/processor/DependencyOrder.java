package io.koraframework.kora.app.annotation.processor;

import com.palantir.javapoet.ClassName;
import io.koraframework.kora.app.annotation.processor.component.ComponentDependency;
import io.koraframework.kora.app.annotation.processor.component.DependencyClaim;
import io.koraframework.kora.app.annotation.processor.component.ResolvedComponent;
import io.koraframework.kora.app.annotation.processor.exception.CircularDependencyException;
import io.koraframework.kora.app.annotation.processor.interceptor.ComponentInterceptor;
import io.koraframework.kora.app.annotation.processor.interceptor.ComponentInterceptors;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Order of components in which every component comes after everything it uses, including the items of its {@code All<T>} collections.
 * An item of a collection may be resolved after the component that requests the collection, every other used component is resolved before its user.
 * Conditions come first, because a component also depends on the conditions of the components that use it.
 */
final class DependencyOrder {
    private final ProcessingContext ctx;
    private final Map<ClassName, ResolvedComponent> conditionByTag;
    private final ComponentInterceptors interceptors;
    private final SequencedSet<ResolvedComponent> ordered = new LinkedHashSet<>();
    private final SequencedMap<ResolvedComponent, Iterator<ResolvedComponent>> path = new LinkedHashMap<>();

    private DependencyOrder(ProcessingContext ctx, List<ResolvedComponent> components, Map<ClassName, ResolvedComponent> conditionByTag) {
        this.ctx = ctx;
        this.conditionByTag = conditionByTag;
        this.interceptors = ComponentInterceptors.parseInterceptors(ctx, components);
    }

    /**
     * @throws CircularDependencyException when an item of a collection uses the component that requests the collection
     */
    static SequencedCollection<ResolvedComponent> order(ProcessingContext ctx, List<ResolvedComponent> components, Map<ClassName, ResolvedComponent> conditionByTag) {
        var order = new DependencyOrder(ctx, components, conditionByTag);
        conditionByTag.values().forEach(order::add);
        components.forEach(order::add);
        return order.ordered;
    }

    private void add(ResolvedComponent component) {
        if (this.ordered.contains(component)) {
            return;
        }
        this.path.put(component, this.usedBy(component));
        while (!this.path.isEmpty()) {
            var current = this.path.lastEntry();
            if (!current.getValue().hasNext()) {
                this.path.pollLastEntry();
                this.ordered.add(current.getKey());
                continue;
            }
            var used = current.getValue().next();
            if (this.ordered.contains(used)) {
                continue;
            }
            if (this.path.containsKey(used)) {
                throw this.cycleException(used);
            }
            this.path.put(used, this.usedBy(used));
        }
    }

    private Iterator<ResolvedComponent> usedBy(ResolvedComponent component) {
        var condition = Stream.ofNullable(component.declaration().condition()).map(this.conditionByTag::get);
        var componentInterceptors = this.interceptors.interceptorsFor(component).stream().map(ComponentInterceptor::component);
        var dependencies = component.dependencies().stream().flatMap(DependencyOrder::singleDependencies);
        var resolvedBefore = Stream.of(condition, componentInterceptors, dependencies)
            .flatMap(Function.identity())
            .filter(used -> used.index() < component.index());
        var items = allOfDependencies(component)
            .flatMap(allOf -> itemsBefore(component, allOf));
        return Stream.concat(resolvedBefore, items).iterator();
    }

    /**
     * Items that have to come before the component that requests the collection.
     * Only a collection of {@code PromiseOf<T>} may contain the component that requests it.
     */
    static Stream<ResolvedComponent> itemsBefore(ResolvedComponent component, ComponentDependency.AllOfDependency allOf) {
        return allOf.getResolvedDependencies().stream()
            .map(ComponentDependency.SingleDependency::component)
            .filter(item -> item != component || allOf.claim().claimType() != DependencyClaim.DependencyClaimType.ALL_OF_PROMISE);
    }

    private static Stream<ResolvedComponent> singleDependencies(ComponentDependency dependency) {
        return switch (dependency) {
            case ComponentDependency.SingleDependency single -> Stream.of(single.component());
            case ComponentDependency.OneOfDependency oneOf -> oneOf.dependencies().stream().map(ComponentDependency.SingleDependency::component);
            case ComponentDependency.AllOfDependency _,
                 ComponentDependency.NullDependency _,
                 ComponentDependency.TypeOfDependency _,
                 ComponentDependency.GraphDependency _,
                 ComponentDependency.PromisedProxyParameterDependency _ -> Stream.empty();
        };
    }

    private static Stream<ComponentDependency.AllOfDependency> allOfDependencies(ResolvedComponent component) {
        return component.dependencies().stream()
            .filter(ComponentDependency.AllOfDependency.class::isInstance)
            .map(ComponentDependency.AllOfDependency.class::cast);
    }

    private CircularDependencyException cycleException(ResolvedComponent cycleStart) {
        var cycle = new ArrayList<>(this.path.sequencedKeySet());
        cycle.subList(0, cycle.indexOf(cycleStart)).clear();
        while (cycle.getFirst().index() < cycle.getLast().index()) {
            Collections.rotate(cycle, 1);
        }
        var item = cycle.getFirst();
        var requester = cycle.getLast();
        var claim = allOfDependencies(requester)
            .filter(allOf -> itemsBefore(requester, allOf).anyMatch(i -> i == item))
            .findFirst()
            .orElseThrow()
            .claim();
        cycle.add(item);
        return CircularDependencyException.ofCollectionItem(this.ctx.elements, cycle.stream().map(ResolvedComponent::declaration).toList(), claim);
    }
}
