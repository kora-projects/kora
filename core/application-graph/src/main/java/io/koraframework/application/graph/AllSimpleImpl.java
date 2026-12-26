package io.koraframework.application.graph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;

final class AllSimpleImpl<T> implements All<T> {
    private final ArrayList<T> values;

    @SafeVarargs
    AllSimpleImpl(Graph graph, NodeWithMapper<?, T>... nodes) {
        this.values = new ArrayList<T>(nodes.length);
        for (var node : nodes) {
            var condition = node.node().condition();
            if (condition == null || condition.apply(graph) instanceof GraphCondition.ConditionResult.Matched) {
                this.values.add(get(graph, node));
            }
        }
    }

    private static <N, V> V get(Graph graph, NodeWithMapper<N, V> node) {
        return node.mapper().apply(graph.get(node.node()));
    }

    @Override
    public Iterator<T> iterator() {
        return Collections.unmodifiableCollection(this.values).iterator();
    }
}
