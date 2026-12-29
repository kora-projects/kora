package io.koraframework.application.graph;

import io.koraframework.application.graph.internal.GraphImpl;
import io.koraframework.application.graph.internal.NodeImpl;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

public class ApplicationGraphDraw {

    private final List<NodeImpl<?>> graphNodes = new ArrayList<>();
    private final Class<?> root;
    private final List<GraphImpl.RequiredSelection> requiredSelections = new ArrayList<>();
    private final Set<Integer> activationRoots = new HashSet<>();
    private final Set<Integer> activationConditions = new HashSet<>();
    private final Map<Integer, List<Integer>> activationDependencies = new HashMap<>();
    private final Map<Integer, Integer> exclusiveRoots = new HashMap<>();

    public ApplicationGraphDraw(Class<?> root) {
        this.root = root;
    }

    public Class<?> getRoot() {
        return root;
    }

    public <T> Node<T> addNode(
        Type type,
        @Nullable Class<?> tag,
        @Nullable Function<Graph, GraphCondition.ConditionResult> condition,
        List<Node<?>> createDependencies,
        List<Node<?>> refreshDependencies,
        List<Node<? extends GraphInterceptor<T>>> interceptors,
        Graph.Factory<? extends T> factory) {
        for (var dependency : createDependencies) {
            switch (dependency) {
                case NodeImpl<?> node -> {
                    if (node.index >= 0 && node.graphDraw != this) {
                        throw new IllegalArgumentException("Graph dependency belongs to another application graph: node index %s, type %s".formatted(node.index, node.type));
                    }
                }
            }
        }

        var node = new NodeImpl<>(
            this,
            type,
            tag,
            condition,
            this.graphNodes.size(),
            createDependencies,
            refreshDependencies,
            interceptors,
            factory
        );
        this.graphNodes.add(node);
        return node;
    }

    /** Registers two roots whose generated conditions are mutually exclusive. */
    public void addExclusiveRootPair(Node<?> first, Node<?> second) {
        if (!(first instanceof NodeImpl<?> a) || !(second instanceof NodeImpl<?> b)
            || a.graphDraw != this || b.graphDraw != this || a.index == b.index
            || exclusiveRoots.containsKey(a.index) || exclusiveRoots.containsKey(b.index)) {
            throw new IllegalArgumentException("Invalid exclusive root pair");
        }
        exclusiveRoots.put(a.index, b.index);
        exclusiveRoots.put(b.index, a.index);
    }

    /** Registers the candidates and consumers of a generated required dependency selection. */
    public void addRequiredSelection(List<Node<?>> nodes, boolean fallbackLast, Node<?> consumer, Map<Node<?>, List<Node<?>>> requiredBy) {
        var indexes = new ArrayList<Integer>();
        var candidates = fallbackLast ? nodes.subList(0, nodes.size() - 1) : nodes;
        candidates.stream().map(node -> ((NodeImpl<?>) node).index).sorted().forEach(indexes::add);
        if (fallbackLast) {
            indexes.add(((NodeImpl<?>) nodes.getLast()).index);
        }
        var consumerIndex = ((NodeImpl<?>) consumer).index;
        for (var selection : requiredSelections) {
            if (selection.candidates().equals(indexes) && selection.fallbackLast() == fallbackLast) {
                selection.consumers().add(consumerIndex);
                return;
            }
            if (!Collections.disjoint(selection.candidates(), indexes)) {
                throw new IllegalArgumentException("Required conditional selections share some, but not all, candidates");
            }
        }
        var requirements = new HashMap<Integer, List<Integer>>();
        requiredBy.forEach((candidate, dependents) -> requirements.put(((NodeImpl<?>) candidate).index,
            dependents.stream().map(dependent -> ((NodeImpl<?>) dependent).index).toList()));
        requiredSelections.add(new GraphImpl.RequiredSelection(indexes, fallbackLast, new ArrayList<>(List.of(consumerIndex)), Map.copyOf(requirements)));
    }

    /** Records roots and condition prerequisites for compiler-generated conditional selections. */
    public void setActivationRoots(List<Node<?>> roots, List<Node<?>> conditions) {
        roots.forEach(node -> this.activationRoots.add(((NodeImpl<?>) node).index));
        conditions.forEach(node -> this.activationConditions.add(((NodeImpl<?>) node).index));
    }

    /** Records DI dependencies separately from the conditions that guard activation. */
    public void addActivationDependencies(Node<?> node, List<Node<?>> dependencies) {
        this.activationDependencies.put(((NodeImpl<?>) node).index,
            dependencies.stream().map(dependency -> ((NodeImpl<?>) dependency).index).toList());
    }

    public InitializedGraph init() {
        var graph = new GraphImpl(this, this.exclusiveRoots, this.requiredSelections,
            this.activationRoots, this.activationConditions, this.activationDependencies);
        graph.init();
        return graph;
    }

    public List<Node<?>> getNodes() {
        return Collections.unmodifiableList(this.graphNodes);
    }

    public int size() {
        return this.graphNodes.size();
    }

    @Nullable
    public Node<?> findNodeByType(Type type) {
        for (var graphNode : this.graphNodes) {
            if (graphNode.type().equals(type) && graphNode.tag() == null) {
                return graphNode;
            }
        }
        return null;
    }

    public List<Node<?>> findNodesByType(Type type, @Nullable Class<?> tag) {
        var result = new ArrayList<Node<?>>();
        for (var graphNode : this.graphNodes) {
            if (graphNode.type().equals(type)) {
                if (Objects.equals(tag, graphNode.tag()) || tag != null && tag.getCanonicalName().equals("io.koraframework.common.Tag.Any")) {
                    result.add(graphNode);
                }
            }
        }
        return result;
    }

    public <T> void replaceNode(Node<T> node, Graph.Factory<? extends T> factory) {
        var casted = (NodeImpl<T>) node;
        this.graphNodes.set(casted.index, new NodeImpl<T>(
            this, casted.type, casted.tag, casted.condition, casted.index, List.of(), List.of(), List.of(), factory
        ));
    }

    public <T> void replaceNodeKeepDependencies(Node<T> node, Graph.Factory<? extends T> factory) {
        var casted = (NodeImpl<T>) node;
        this.graphNodes.set(casted.index, new NodeImpl<T>(
            this, casted.type, casted.tag, casted.condition, casted.index, casted.createDependencies, casted.refreshDependencies, List.of(), factory
        ));
    }

    @SuppressWarnings("unchecked")
    public ApplicationGraphDraw copy() {
        var draw = new ApplicationGraphDraw(this.root);
        var nodes = new ArrayList<>(this.graphNodes);
        var it = nodes.listIterator();
        class Helper {
            <T> void addNode(ApplicationGraphDraw draw, NodeImpl<T> node) {
                var createDependencies = new ArrayList<Node<?>>(node.createDependencies.size());
                for (var dependency : node.createDependencies) {
                    switch (dependency) {
                        case NodeImpl<?> v -> {
                            createDependencies.add(draw.graphNodes.get(v.index));
                        }
                    }
                }
                var refreshDependencies = new ArrayList<Node<?>>(node.refreshDependencies.size());
                for (var dependency : node.refreshDependencies) {
                    switch (dependency) {
                        case NodeImpl<?> v -> {
                            refreshDependencies.add(draw.graphNodes.get(v.index));
                        }
                    }
                }
                var interceptors = new ArrayList<Node<? extends GraphInterceptor<T>>>(node.interceptors.size());
                for (var interceptor : node.interceptors) {
                    interceptors.add((Node<? extends GraphInterceptor<T>>) draw.graphNodes.get(((NodeImpl<?>) interceptor).index));
                }

                var condition = node.condition();
                var replacedNode = draw.<T>addNode(
                    node.type(),
                    node.tag(),
                    condition == null ? null : graph -> condition.apply(ReplacedGraphFactory.replaced(nodes, graph)),
                    createDependencies,
                    refreshDependencies,
                    interceptors,
                    new ReplacedGraphFactory<>(nodes, node)
                );
                it.set((NodeImpl<?>) replacedNode);
            }
        }
        var helper = new Helper();
        while (it.hasNext()) {
            var node = it.next();
            helper.addNode(draw, node);
        }
        draw.exclusiveRoots.putAll(this.exclusiveRoots);
        draw.requiredSelections.addAll(this.requiredSelections);
        draw.activationRoots.addAll(this.activationRoots);
        draw.activationConditions.addAll(this.activationConditions);
        draw.activationDependencies.putAll(this.activationDependencies);
        return draw;
    }

    @SuppressWarnings("unchecked")
    static class ReplacedGraphFactory<T> implements Graph.Factory<T> {
        final List<NodeImpl<?>> nodes;
        final NodeImpl<T> node;

        public ReplacedGraphFactory(List<NodeImpl<?>> nodes, NodeImpl<T> node) {
            this.nodes = nodes;
            this.node = node;
        }

        @Override
        public T get(RefreshableGraph graph) throws Exception {
            return node.factory.get(replaced(this.nodes, graph));
        }

        static RefreshableGraph replaced(List<NodeImpl<?>> nodes, Graph graph) {
            return new RefreshableGraph() {
                @Override
                public void refresh(Node<?> fromNode) {
                    ((RefreshableGraph) graph).refresh(switch (fromNode) {
                        case NodeImpl<?> n -> nodes.get(n.index);
                    });
                }

                @Override
                public ApplicationGraphDraw draw() {
                    return graph.draw();
                }

                @Override
                public <N> N get(Node<? extends N> node1) {
                    return switch (node1) {
                        case NodeImpl<? extends N> n -> graph.get((Node<N>) nodes.get(n.index));
                    };
                }

                @Override
                public <N> @Nullable N getNullable(Node<? extends N> node) {
                    return graph.getNullable((Node<N>) nodes.get(((NodeImpl<?>) node).index));
                }

                @Override
                public <N> ValueOf<N> valueOf(Node<? extends N> node1) {
                    return switch (node1) {
                        case NodeImpl<? extends N> n -> graph.valueOf((Node<N>) nodes.get(n.index));
                    };
                }

                @Override
                public <N> PromiseOf<N> promiseOf(Node<? extends N> node1) {
                    return switch (node1) {
                        case NodeImpl<? extends N> n -> graph.promiseOf((Node<N>) nodes.get(n.index));
                    };
                }

                @Override
                public <N, V> PromiseOf<V> getOnePromiseOf(NodeWithMapper<N, V>... oneOfNodes) {
                    NodeWithMapper<N, V>[] fixed = new NodeWithMapper[oneOfNodes.length];
                    for (int i = 0; i < oneOfNodes.length; i++) {
                        switch (oneOfNodes[i].node()) {
                            case NodeImpl<? extends N> n -> fixed[i] = new NodeWithMapper<>((Node<N>) nodes.get(n.index), oneOfNodes[i].mapper());
                        }
                    }

                    return graph.getOnePromiseOf(fixed);
                }
            };
        }
    }

    public ApplicationGraphDraw subgraph(List<Node<?>> excludeTransitive, Iterable<Node<?>> rootNodes) {
        var seen = new TreeMap<Integer, Integer>();
        var excludeTransitiveSet = excludeTransitive.stream().map(n -> ((NodeImpl<?>) n).index).collect(Collectors.toSet());

        var subgraph = new ApplicationGraphDraw(this.root);
        var visitor = new Object() {
            public <T> Node<T> accept(NodeImpl<T> node) {
                if (!seen.containsKey(node.index)) {
                    var dependencyNodes = new ArrayList<Node<?>>();
                    var interceptors = new ArrayList<Node<? extends GraphInterceptor<T>>>();
                    if (!excludeTransitiveSet.contains(node.index)) {
                        for (var dependencyNode : node.createDependencies) {
                            switch (dependencyNode) {
                                case NodeImpl<?> v -> {
                                    var n = this.accept(v);
                                    dependencyNodes.add(n);
                                }
                            }
                        }
                    }
                    for (var interceptor : node.interceptors) {
                        interceptors.add(this.accept((NodeImpl<? extends GraphInterceptor<T>>) interceptor));
                    }
                    Graph.Factory<T> factory = graph -> node.factory.get(this.remapped(graph));
                    var condition = node.condition();
                    var newNode = (NodeImpl<T>) subgraph.addNode(node.type(), node.tag(),
                        condition == null ? null : graph -> condition.apply(this.remapped(graph)),
                        dependencyNodes, dependencyNodes, interceptors, factory);// todo
                    seen.put(node.index, newNode.index);
                    return newNode;
                }
                var index = seen.get(node.index);
                @SuppressWarnings("unchecked")
                var newNode = (Node<T>) subgraph.graphNodes.get(index);
                return newNode;
            }

            private RefreshableGraph remapped(Graph graph) {
                return new RefreshableGraph() {
                    @Override
                    public void refresh(Node<?> fromNode) {
                        var casted = (NodeImpl<?>) fromNode;
                        var realNode = (Node<?>) subgraph.graphNodes.get(seen.get(casted.index));
                        ((RefreshableGraph) graph).refresh(realNode);
                    }

                    @Override
                    public ApplicationGraphDraw draw() {
                        return subgraph;
                    }


                    @Override
                    public <Q> Q get(Node<? extends Q> node1) {
                        var casted = (NodeImpl<? extends Q>) node1;
                        @SuppressWarnings("unchecked")
                        var realNode = (Node<Q>) subgraph.graphNodes.get(seen.get(casted.index));
                        return graph.get(realNode);
                    }

                    @Override
                    public <Q> @Nullable Q getNullable(Node<? extends Q> node) {
                        @SuppressWarnings("unchecked")
                        var realNode = (Node<Q>) subgraph.graphNodes.get(seen.get(((NodeImpl<?>) node).index));
                        return graph.getNullable(realNode);
                    }

                    @Override
                    public <Q> ValueOf<Q> valueOf(Node<? extends Q> node1) {
                        var casted = (NodeImpl<? extends Q>) node1;
                        @SuppressWarnings("unchecked")
                        var realNode = (Node<Q>) subgraph.graphNodes.get(seen.get(casted.index));
                        return graph.valueOf(realNode);
                    }

                    @Override
                    public <Q> PromiseOf<Q> promiseOf(Node<? extends Q> node1) {
                        var casted = (NodeImpl<? extends Q>) node1;
                        @SuppressWarnings("unchecked")
                        var realNode = (Node<? extends Q>) subgraph.graphNodes.get(seen.get(casted.index));
                        return graph.promiseOf(realNode);
                    }


                    @Override
                    @SuppressWarnings("unchecked")
                    public <N, V> PromiseOf<V> getOnePromiseOf(NodeWithMapper<N, V>... oneOfNodes) {
                        NodeWithMapper<N, V>[] fixed = new NodeWithMapper[oneOfNodes.length];
                        for (int i = 0; i < oneOfNodes.length; i++) {
                            switch (oneOfNodes[i].node()) {
                                case NodeImpl<? extends N> n -> fixed[i] = new NodeWithMapper<>((Node<N>) subgraph.graphNodes.get(seen.get(n.index)), oneOfNodes[i].mapper());
                            }
                        }

                        return graph.getOnePromiseOf(fixed);
                    }
                };
            }
        };
        for (var rootNode : rootNodes) {
            var casted = (NodeImpl<?>) rootNode;
            var subgraphRoot = (NodeImpl<?>) visitor.accept(this.graphNodes.get(casted.index));
            subgraph.activationRoots.add(subgraphRoot.index);
        }
        this.exclusiveRoots.forEach((first, second) -> {
            var a = seen.get(first);
            var b = seen.get(second);
            if (a != null && b != null) {
                subgraph.exclusiveRoots.put(a, b);
            }
        });
        for (var selection : this.requiredSelections) {
            if (selection.candidates().stream().allMatch(seen::containsKey)) {
                var consumers = selection.consumers().stream().filter(seen::containsKey).map(seen::get).toList();
                if (!consumers.isEmpty()) {
                    var requirements = new HashMap<Integer, List<Integer>>();
                    selection.requiredBy().forEach((candidate, dependents) -> requirements.put(seen.get(candidate),
                        dependents.stream().filter(seen::containsKey).map(seen::get).toList()));
                    subgraph.requiredSelections.add(new GraphImpl.RequiredSelection(
                        selection.candidates().stream().map(seen::get).toList(), selection.fallbackLast(), consumers, Map.copyOf(requirements)));
                }
            }
        }
        this.activationRoots.stream().filter(seen::containsKey).map(seen::get).forEach(subgraph.activationRoots::add);
        this.activationConditions.stream().filter(seen::containsKey).map(seen::get).forEach(subgraph.activationConditions::add);
        this.activationDependencies.forEach((node, dependencies) -> {
            if (seen.containsKey(node)) {
                subgraph.activationDependencies.put(seen.get(node), dependencies.stream().filter(seen::containsKey).map(seen::get).toList());
            }
        });
        return subgraph;
    }
}
