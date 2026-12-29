package io.koraframework.application.graph.internal;

import io.koraframework.application.graph.*;
import io.koraframework.application.graph.exception.MoreThanOneConditionalNodeMatches;
import io.koraframework.application.graph.exception.NoneOfConditionalNodeMatches;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;

public final class GraphImpl implements InitializedGraph {
    private static final long SLOW_NODE_INIT_THRESHOLD = Long.parseLong(System.getProperty("kora.graph.slowNodeInitThresholdMillis", "100"));
    private static final CompletableFuture<Void> EMPTY_FUTURE = CompletableFuture.completedFuture(null);

    private final ApplicationGraphDraw draw;
    private final Logger logger;
    private final Map<Integer, Integer> exclusiveRoots;
    private final Map<Integer, RequiredSelection> requiredSelections;
    private final Set<Integer> activationRoots;
    private final Set<Integer> activationConditions;
    private final Map<Integer, List<Integer>> activationDependencies;
    private final Set<Integer> branchDependencies;
    private final List<List<Integer>> activationDependents;
    private final List<List<Integer>> activationEdges;

    public record RequiredSelection(List<Integer> candidates, boolean fallbackLast, List<Integer> consumers, Map<Integer, List<Integer>> requiredBy) {}
    private final Set<Integer> refreshListenerNodes = new HashSet<>();

    private volatile AtomicReferenceArray<@Nullable Object> objects;
    private final ReentrantLock initLock = new ReentrantLock();
    private volatile boolean released = false;

    public GraphImpl(ApplicationGraphDraw draw) {
        this(draw, Map.of());
    }

    public GraphImpl(ApplicationGraphDraw draw, Map<Integer, Integer> exclusiveRoots) {
        this(draw, exclusiveRoots, List.of(), Set.of(), Set.of(), Map.of());
    }

    public GraphImpl(ApplicationGraphDraw draw, Map<Integer, Integer> exclusiveRoots, List<RequiredSelection> selections,
                     Set<Integer> activationRoots, Set<Integer> activationConditions, Map<Integer, List<Integer>> extraDependencies) {
        this.draw = draw;
        this.exclusiveRoots = Map.copyOf(exclusiveRoots);
        var requiredSelections = new HashMap<Integer, RequiredSelection>();
        for (var selection : selections) {
            var snapshot = new RequiredSelection(List.copyOf(selection.candidates()), selection.fallbackLast(), List.copyOf(selection.consumers()), Map.copyOf(selection.requiredBy()));
            for (var candidate : snapshot.candidates()) {
                requiredSelections.put(candidate, snapshot);
            }
        }
        this.requiredSelections = Map.copyOf(requiredSelections);
        this.activationRoots = Set.copyOf(activationRoots);
        this.activationConditions = Set.copyOf(activationConditions);
        this.activationDependencies = Map.copyOf(extraDependencies);
        var dependencies = new ArrayList<List<Integer>>(draw.size());
        var dependents = new ArrayList<List<Integer>>(draw.size());
        var switchingNodes = new HashSet<>(requiredSelections.keySet());
        switchingNodes.addAll(exclusiveRoots.keySet());
        if (!switchingNodes.isEmpty() && !activationRoots.isEmpty()) {
            for (int i = 0; i < draw.size(); i++) {
                dependents.add(new ArrayList<>());
            }
            for (var entry : draw.getNodes()) {
                var node = (NodeImpl<?>) entry;
                var edges = new LinkedHashSet<>(extraDependencies.getOrDefault(node.index, List.of()));
                for (var dependency : node.createDependencies) {
                    edges.add(toImpl(draw, dependency).index);
                }
                for (var dependency : node.refreshDependencies) {
                    edges.add(toImpl(draw, dependency).index);
                }
                for (var interceptor : node.interceptors) {
                    edges.add(toImpl(draw, interceptor).index);
                }
                dependencies.add(List.copyOf(edges));
                for (var dependency : edges) {
                    dependents.get(dependency).add(node.index);
                }
            }
            var guarded = transitiveDependencies(dependencies, switchingNodes);
            guarded.removeAll(transitiveDependencies(dependencies, activationConditions));
            guarded.removeAll(switchingNodes);
            this.branchDependencies = Set.copyOf(guarded);
        } else {
            this.branchDependencies = Set.of();
        }
        this.activationDependents = dependents;
        this.activationEdges = dependencies;

        this.logger = LoggerFactory.getLogger(this.draw.getRoot());
        this.objects = new AtomicReferenceArray<>(this.draw.size());
    }

    private static Set<Integer> transitiveDependencies(List<List<Integer>> dependencies, Set<Integer> initial) {
        var pending = new ArrayDeque<>(initial);
        var visited = new HashSet<Integer>();
        while (!pending.isEmpty()) {
            var index = pending.removeFirst();
            if (visited.add(index)) {
                pending.addAll(dependencies.get(index));
            }
        }
        return visited;
    }

    @Override
    public ApplicationGraphDraw draw() {
        return this.draw;
    }

    private record GraphConditionKey(ApplicationGraphDraw draw, Node<? extends GraphCondition> node) {
        @Override
        public int hashCode() {return toImpl(draw, node).index;}

        @Override
        public boolean equals(Object obj) {return obj instanceof GraphConditionKey(var draw, var node) && node == this.node && draw == this.draw;}
    }

    private record ConditionFailedGraphValue(GraphCondition.ConditionResult.Failed reason, boolean stoppedForReplacement) {
        private ConditionFailedGraphValue(GraphCondition.ConditionResult.Failed reason) {
            this(reason, false);
        }
    }

    private final ConcurrentMap<GraphConditionKey, GraphCondition.ConditionResult> conditionResultsCache = new ConcurrentHashMap<>();

    @Override
    public GraphCondition condition(Node<? extends GraphCondition> node) {
        return () -> conditionResultsCache.computeIfAbsent(
            new GraphConditionKey(draw, node),
            key -> get(key.node).eval()
        );
    }

    @Override
    public <T> T get(Node<? extends T> node) {
        return getImpl(this.draw, this.objects, node);
    }

    @Override
    public <T> @Nullable T getNullable(Node<? extends T> node) {
        if (this.objects.get(toImpl(this.draw, node).index) instanceof ConditionFailedGraphValue) {
            return null;
        }
        return InitializedGraph.super.getNullable(node);
    }

    private static <T> NodeImpl<T> toImpl(ApplicationGraphDraw draw, Node<T> node) {
        if (node instanceof NodeImpl<T> impl) {
            if (impl.graphDraw != draw) {
                throw new IllegalArgumentException("Graph node belongs to another application graph: node index %s, type %s".formatted(impl.index, impl.type));
            }
            return impl;
        } else {
            throw new IllegalArgumentException("Unsupported graph node implementation: " + node.getClass().getName());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T getImpl(ApplicationGraphDraw draw, AtomicReferenceArray<@Nullable Object> objects, Node<? extends T> node) {
        var value = objects.get(toImpl(draw, node).index);
        if (value == null) {
            throw new IllegalStateException("Graph node value was not initialized: " + node);
        }
        if (value instanceof ConditionFailedGraphValue(GraphCondition.ConditionResult.Failed(var reason), _)) {
            throw new IllegalStateException("Graph node value was not initialized because condition failed: " + reason);
        }
        return (T) value;
    }

    @Override
    public <T> ValueOf<T> valueOf(final Node<? extends T> node) {
        var _ = toImpl(draw, node);
        return () -> GraphImpl.this.get(node);
    }

    @Override
    public <T> PromiseOf<T> promiseOf(final Node<? extends T> node) {
        var _ = toImpl(draw, node);
        return () -> Optional.of(this.get(node));
    }

    @Override
    public <N, V> PromiseOf<V> getOnePromiseOf(NodeWithMapper<N, V>... nodes) {
        for (var node : nodes) {
            var _ = toImpl(draw, node.node());
        }
        return () -> Optional.of(this.getOneOf(nodes));
    }

    @Override
    public void refresh(Node<?> fromNodeRaw) {
        var fromNode = toImpl(draw, fromNodeRaw);
        var root = new BitSet(this.objects.length());
        root.set(fromNode.index);
        this.initLock.lock();
        try {
            if (this.released) {
                throw new IllegalStateException("Application graph is released and can't be refreshed");
            }

            logger.debug("Dependency container refreshing from node {} of class {}...", fromNode.index, this.objects.get(fromNode.index).getClass());
            final long started = logger.isDebugEnabled() ? started() : 0;
            this.initializeSubgraph(fromNode.index);
            if (logger.isDebugEnabled()) {
                logger.debug("Dependency container refreshed in {}", tookForLogging(started));
            }
        } catch (Throwable e) {
            logger.debug("Dependency container refresh error", e);
            throw e;
        } finally {
            this.initLock.unlock();
        }
    }

    @Override
    public void init() {
        var root = new BitSet(this.objects.length());
        root.set(0, this.objects.length());
        this.initLock.lock();

        try {
            if (this.released) {
                throw new IllegalStateException("Application graph is released and can't be initialized");
            }

            logger.debug("Dependency container initializing...");
            final long started = started();
            this.initializeSubgraph(0);
            logger.debug("Dependency container initialized in {}", tookForLogging(started));
        } catch (Exception e) {
            logger.debug("Dependency container initialization failed", e);
            throw e;
        } finally {
            this.initLock.unlock();
        }
    }

    @Override
    public void release() {
        var root = new BitSet(this.objects.length());
        root.set(0, this.objects.length());
        this.initLock.lock();
        this.released = true;
        logger.debug("Dependency container releasing...");
        final long started = started();
        try {
            this.releaseNodes(this.objects, root);
            logger.debug("Dependency container released in {}", tookForLogging(started));
        } catch (Exception e) {
            logger.debug("Dependency container releasing failed", e);
            throw e;
        } finally {
            this.initLock.unlock();
        }
    }

    private void initializeSubgraph(int startFrom) {
        logger.trace("Materializing graph objects {}", startFrom);
        this.conditionResultsCache.clear();
        var tmpGraph = new TmpGraph(this);
        var errors = tmpGraph.init(startFrom);
        if (!errors.isEmpty()) {
            try {
                this.releaseNodes(tmpGraph.tmpArray, tmpGraph.initialized);
            } catch (Throwable e) {
                this.logger.warn("Error on releasing temporary objects after init error", e);
            }
            if (errors.size() == 1) {
                switch (errors.getFirst()) {
                    case RuntimeException re -> throw re;
                    case Error e -> throw e;
                    case null -> throw new IllegalStateException("Kora internal error: graph initialization failed with null error");
                    default -> throw new IllegalStateException("Application graph failed to initialize; see cause for failed component", errors.getFirst());
                }
            }
            var re = new IllegalStateException("Application graph failed to initialize with %d errors; see suppressed exceptions".formatted(errors.size()));
            for (var error : errors) {
                if (error != re) {
                    re.addSuppressed(error);
                }
            }
            throw re;
        }
        var oldObjects = this.objects;
        this.objects = tmpGraph.tmpArray;
        for (var newValue : tmpGraph.newValueOf) {
            newValue.tmpGraph = GraphImpl.this;
        }
        for (var newPromise : tmpGraph.newPromises) {
            newPromise.graph = GraphImpl.this;
        }
        try {
            var retired = (BitSet) tmpGraph.initialized.clone();
            retired.or(tmpGraph.deactivated);
            this.releaseNodes(oldObjects, retired);
        } catch (Throwable e) {
            this.logger.warn("Error on releasing temporary objects after init error", e);
        }
        logger.trace("Dependency container refreshed, calling interceptors...");
        for (var refreshListenerNode : this.refreshListenerNodes) {
            if (this.objects.get(refreshListenerNode) instanceof RefreshListener refreshListener) {
                try {
                    refreshListener.graphRefreshed();
                } catch (Exception e) {
                    logger.warn("Exception caught when calling listener.graphRefreshed(), object={}", refreshListener);
                }
            }
        }
        this.conditionResultsCache.putAll(tmpGraph.conditionResultsCache);
        tmpGraph.delegate = this;
        logger.trace("Dependency container refreshed, ");
    }

    private void releaseNodes(AtomicReferenceArray<Object> objects, BitSet root) {
        if (root.isEmpty()) {
            return;
        }
        var release = new CompletableFuture<?>[objects.length()];
        var locks = new ArrayList<ReadWriteLock>(objects.length());
        for (int i = 0; i < this.draw.getNodes().size(); i++) {
            var lock = new ReentrantReadWriteLock();
            locks.add(lock);
        }
        var barrier = new CyclicBarrier(root.cardinality());
        for (int i = objects.length() - 1; i >= 0; i--) {
            if (!root.get(i)) {
                release[i] = EMPTY_FUTURE;
                continue;
            }
            var node = toImpl(draw, this.draw.getNodes().get(i));
            var future = new CompletableFuture<@Nullable Void>();
            var lock = locks.get(i);
            Thread.ofVirtual().name("release-" + i).start(() -> {
                for (var dependencyNode : node.createDependencies) {
                    locks.get(toImpl(draw, dependencyNode).index).readLock().lock();
                }
                for (var interceptorNode : node.interceptors) {
                    locks.get(toImpl(draw, interceptorNode).index).readLock().lock();
                }
                try {
                    barrier.await();
                } catch (InterruptedException | BrokenBarrierException e) {
                    future.completeExceptionally(e); // todo do we need to ignore it maybe?
                    return;
                }

                lock.writeLock().lock();
                try {
                    this.release(objects, node);
                    future.complete(null);
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                } finally {
                    lock.writeLock().unlock();
                    for (var dependencyNode : node.createDependencies) {
                        locks.get(toImpl(draw, dependencyNode).index).readLock().unlock();
                    }
                    for (var interceptorNode : node.interceptors) {
                        locks.get(toImpl(draw, interceptorNode).index).readLock().unlock();
                    }
                }
            });
            release[i] = future;
        }
        // todo await
        CompletableFuture.allOf(release).join();
    }

    private <T> void release(AtomicReferenceArray<@Nullable Object> objects, NodeImpl<T> node) throws Throwable {
        @SuppressWarnings("unchecked")
        T object = (T) objects.get(node.index);
        if (object == null || object instanceof ConditionFailedGraphValue) {
            return;
        }
        var i = node.interceptors.listIterator(node.interceptors.size());
        var error = (Throwable) null;
        while (i.hasPrevious()) {
            var interceptorNode = (NodeImpl<? extends GraphInterceptor<T>>) i.previous();
            @SuppressWarnings("unchecked")
            var interceptor = (GraphInterceptor<T>) objects.get(interceptorNode.index);
            this.logger.trace("Intercepting release node {} of class {} with node {} of class {}", node.index, object.getClass(), interceptorNode.index, interceptor.getClass());
            try {
                var intercepted = interceptor.beforeRelease(object);
                logger.trace("Intercepting release node {} of class {} with node {} of class {} complete", node.index, object.getClass(), interceptorNode.index, interceptor.getClass());
                object = intercepted;
            } catch (Throwable e) {
                this.logger.trace("Intercepting release node {} of class {} with node {} of class {} error", node.index, object.getClass(), interceptorNode.index, interceptor.getClass(), e);
                if (error == null) {
                    error = e;
                } else {
                    error.addSuppressed(e);
                }
            }
        }
        if (object instanceof Lifecycle lifecycle) {
            try {
                lifecycle.release();
            } catch (Throwable e) {
                if (error == null) {
                    error = e;
                } else {
                    error.addSuppressed(e);
                }
            }
            logger.trace("Node {} of class {} released", node.index, object.getClass());
        }
        if (object instanceof AutoCloseable closeable) {
            logger.trace("Releasing node {} of class {}", node.index, object.getClass());
            try {
                closeable.close();
            } catch (Throwable e) {
                if (error == null) {
                    error = e;
                } else {
                    error.addSuppressed(e);
                }
            }
            logger.trace("Node {} of class {} released", node.index, object.getClass());
        }
        if (error != null) {
            throw error;
        }
    }

    private static class TmpGraph implements RefreshableGraph {
        private final GraphImpl rootGraph;
        private final AtomicReferenceArray<@Nullable Object> tmpArray;
        private final Collection<TmpValueOf<?>> newValueOf = new ConcurrentLinkedDeque<>();
        private final Collection<BasePromiseOf<?>> newPromises = new ConcurrentLinkedDeque<>();
        private final AtomicReferenceArray<@Nullable CompletableFuture<@Nullable Void>> inits;
        private final BitSet initialized;
        private final BitSet deactivated;
        private final Map<RequiredSelection, CompletableFuture<Integer>> selectedNodes = new ConcurrentHashMap<>();
        private final Object selectionReleaseLock = new Object();
        private final boolean debugEnabled;
        @Nullable
        public volatile GraphImpl delegate;

        private TmpGraph(GraphImpl rootGraph) {
            this.rootGraph = rootGraph;
            this.tmpArray = new AtomicReferenceArray<>(this.rootGraph.objects.length());
            for (int i = 0; i < this.rootGraph.objects.length(); i++) {
                this.tmpArray.set(i, this.rootGraph.objects.get(i));
            }
            this.inits = new AtomicReferenceArray<>(this.tmpArray.length());
            this.initialized = new BitSet(this.tmpArray.length());
            this.deactivated = new BitSet(this.tmpArray.length());
            this.debugEnabled = this.rootGraph.logger.isDebugEnabled();
        }

        private final ConcurrentMap<GraphConditionKey, GraphCondition.ConditionResult> conditionResultsCache = new ConcurrentHashMap<>();

        @Override
        public GraphCondition condition(Node<? extends GraphCondition> node) {
            var delegate = this.delegate;
            if (delegate != null) {
                return delegate.condition(node);
            }
            return () -> conditionResultsCache.computeIfAbsent(
                new GraphConditionKey(this.rootGraph.draw, node),
                key -> get(key.node).eval()
            );
        }

        @Override
        public ApplicationGraphDraw draw() {
            return this.rootGraph.draw();
        }

        @Override
        public <T> T get(Node<? extends T> node) {
            var delegate = this.delegate;
            if (delegate != null) {
                return delegate.get(node);
            }
            var index = toImpl(this.rootGraph.draw, node).index;
            // TestKoraAppGraph may access nodes in a weird order
            this.awaitInit(index, node);
            return getImpl(this.rootGraph.draw, this.tmpArray, node);
        }

        @Override
        public <T> @Nullable T getNullable(Node<? extends T> node) {
            var delegate = this.delegate;
            if (delegate != null) {
                return delegate.getNullable(node);
            }
            var index = toImpl(this.rootGraph.draw, node).index;
            var condition = node.condition();
            if (condition != null && condition.apply(this) instanceof GraphCondition.ConditionResult.Failed) {
                return null;
            }
            this.awaitInit(index, node);
            return this.tmpArray.get(index) instanceof ConditionFailedGraphValue ? null : get(node);
        }

        private void awaitInit(int index, Node<?> node) {
            var init = this.inits.get(index);
            if (init == null) {
                return;
            }
            try {
                init.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for graph node to initialize: " + node, e);
            } catch (ExecutionException e) {
                throw new IllegalStateException("Graph node failed to initialize: " + node, e.getCause());
            }
        }

        @Override
        public final <T> ValueOf<T> valueOf(Node<? extends T> node) {
            var delegate = this.delegate;
            if (delegate != null) {
                return delegate.valueOf(node);
            }

            var casted = (NodeImpl<? extends T>) node;
            // dirty hack to make copied graph work with valueOf
            @SuppressWarnings("unchecked")
            var fixed = (NodeImpl<? extends T>) this.rootGraph.draw.getNodes().get(casted.index);
            var value = new TmpValueOf<T>(fixed, this);
            this.newValueOf.add(value);
            return value;
        }

        @Override
        public final <T> PromiseOf<T> promiseOf(Node<? extends T> node) {
            var delegate = this.delegate;
            if (delegate != null) {
                return delegate.promiseOf(node);
            }

            var casted = (NodeImpl<? extends T>) node;
            // dirty hack to make copied graph work with valueOf
            @SuppressWarnings("unchecked")
            var fixed = (NodeImpl<? extends T>) this.rootGraph.draw.getNodes().get(casted.index);
            var promise = new PromiseOfImpl<T>(fixed);
            this.newPromises.add(promise);
            return promise;
        }

        @Override
        @SuppressWarnings("unchecked")
        public final <N, V> PromiseOf<V> getOnePromiseOf(NodeWithMapper<N, V>... nodes) {
            var delegate = this.delegate;
            if (delegate != null) {
                return delegate.getOnePromiseOf(nodes);
            }

            NodeWithMapper<N, V>[] fixedNodes = new NodeWithMapper[nodes.length];

            for (int i = 0; i < nodes.length; i++) {
                var node = nodes[i];
                toImpl(this.rootGraph.draw, node.node());
                var casted = (NodeImpl<? extends N>) toImpl(this.rootGraph.draw, node.node());
                var fixed = (NodeImpl<? extends N>) this.rootGraph.draw.getNodes().get(casted.index);
                fixedNodes[i] = new NodeWithMapper<>(fixed, node.mapper());
            }

            var promise = new PromiseOfOneConditionalImpl<>(fixedNodes);
            this.newPromises.add(promise);
            return promise;
        }

        @Override
        @SafeVarargs
        public final <N, V> V getOneOf(NodeWithMapper<N, V>... nodes) {
            var delegate = this.delegate;
            if (delegate != null) {
                return delegate.getOneOf(nodes);
            }
            return RefreshableGraph.super.getOneOf(nodes);
        }

        @Override
        @SafeVarargs
        public final <N, V> ValueOf<V> getOneValueOf(NodeWithMapper<N, V>... nodes) {
            var delegate = this.delegate;
            if (delegate != null) {
                return delegate.getOneValueOf(nodes);
            }
            return RefreshableGraph.super.getOneValueOf(nodes);
        }

        private <T> void createNode(int startFrom, NodeImpl<T> node) throws Exception {
            @SuppressWarnings("unchecked")
            T oldObject = (T) this.rootGraph.objects.get(node.index);
            var selection = this.rootGraph.requiredSelections.get(node.index);
            var selected = selection == null ? -1 : this.awaitRequiredSelection(selection);
            if (selection != null) {
                if (selected >= 0 && selected != node.index) {
                    var condition = node.condition();
                    var result = condition == null ? null : condition.apply(this);
                    var reason = result instanceof GraphCondition.ConditionResult.Failed failed ? failed
                        : new GraphCondition.ConditionResult.Failed("Another conditional candidate was selected");
                    this.deactivate(node, oldObject, reason);
                    return;
                }
            }
            var gatedDependency = this.rootGraph.branchDependencies.contains(node.index);
            if (gatedDependency && !this.isBranchDependencyNeeded(node.index)) {
                this.deactivate(node, oldObject, new GraphCondition.ConditionResult.Failed("No active component needs this branch dependency"));
                return;
            }
            for (var dependencyNode : node.createDependencies) {
                try {
                    var init = this.inits.get(toImpl(rootGraph.draw, dependencyNode).index);
                    if (init != null) {
                        init.get();
                    }
                } catch (ExecutionException _) {
                    throw new DependencyInitializationFailedException();
                }
            }
            for (var interceptorNode : node.interceptors) {
                var init = this.inits.get(toImpl(rootGraph.draw, interceptorNode).index);
                if (init != null) {
                    init.get();
                }
            }
            if (oldObject != null && node.index != startFrom) {
                var dependencyChanged = false;
                for (var dependency : node.refreshDependencies) {
                    var dependencyIndex = toImpl(rootGraph.draw, dependency).index;
                    if (gatedDependency && this.rootGraph.activationConditions.contains(dependencyIndex)
                        && !this.rootGraph.activationDependencies.getOrDefault(node.index, List.of()).contains(dependencyIndex)) {
                        // The activation check already evaluated the guard. Its identity does not change the resource.
                        continue;
                    }
                    this.awaitInit(dependencyIndex, dependency);
                    if (rootGraph.objects.get(dependencyIndex) != this.tmpArray.get(dependencyIndex)) {
                        dependencyChanged = true;
                        break;
                    }
                }
                for (var dependency : node.interceptors) {
                    if (rootGraph.get(dependency) != get(dependency)) { // ref equals is intended
                        dependencyChanged = true;
                        break;
                    }
                }
                if (!dependencyChanged && !((gatedDependency || selected == node.index) && oldObject instanceof ConditionFailedGraphValue)
                    && !this.retryStoppedRoot(node)) {
                    return;
                }
            }
            if (node.condition() != null) {
                switch (node.condition().apply(this)) {
                    case GraphCondition.ConditionResult.Matched _ -> {}
                    case GraphCondition.ConditionResult.Failed failed -> {
                        this.rootGraph.logger.trace("Creating node {} canceled: {}", node.index, failed.reason());
                        this.deactivate(node, oldObject, failed);
                        return;
                    }
                }
            }


            if (this.rootGraph.logger.isTraceEnabled()) {
                var dependenciesStr = node.createDependencies.stream().map(Node::toString).collect(Collectors.joining(",", "[", "]"));
                this.rootGraph.logger.trace("Creating node {}, dependencies {}", node.index, dependenciesStr);
            }

            if (selection != null && selected == node.index) {
                for (var candidate : selection.candidates()) {
                    if (candidate != node.index) {
                        this.stopSelectionBranch(candidate);
                    }
                }
            }
            var peer = this.rootGraph.exclusiveRoots.get(node.index);
            if (peer != null) {
                if (this.rootGraph.activationEdges.isEmpty()) {
                    this.stopExclusiveRoot(peer);
                } else {
                    this.stopSelectionBranch(peer);
                }
            }
            var newObject = Objects.requireNonNull(node.factory.get(this));
            if (!this.stoppedForReplacement(node.index) && this.isUnchanged(newObject, oldObject)) {
                if (newObject instanceof Lifecycle lifecycle) {
                    lifecycle.release();
                } else if (newObject instanceof Closeable closeable) {
                    closeable.close();
                }
                return;
            }
            synchronized (TmpGraph.this) {
                this.initialized.set(node.index);
            }
            this.tmpArray.set(node.index, newObject);
            if (newObject instanceof RefreshListener) {
                synchronized (this.rootGraph.refreshListenerNodes) {
                    this.rootGraph.refreshListenerNodes.add(node.index);
                }
            }
            this.rootGraph.logger.trace("Created node {} {}", node.index, newObject.getClass());
            if (newObject instanceof Lifecycle lifecycle) {
                this.initializeNode(node, lifecycle);
            }
            for (var interceptorNode : node.interceptors) {
                var interceptor = (NodeImpl<? extends GraphInterceptor<T>>) interceptorNode;
                var interceptorObject = (GraphInterceptor<T>) this.get(interceptor);
                // todo handle somehow errors on that stage?
                this.rootGraph.logger.trace("Intercepting init node {} of class {} with node {} of class {}", node.index, newObject.getClass(), interceptor.index, interceptorObject.getClass());
                try {
                    var intercepted = interceptorObject.afterInit(newObject);
                    this.rootGraph.logger.trace("Intercepting init node {} of class {} with node {} of class {} complete", node.index, newObject.getClass(), interceptor.index, interceptorObject.getClass());
                    newObject = intercepted;
                } catch (RuntimeException | Error e) {
                    this.rootGraph.logger.trace("Intercepting init node {} of class {} with node {} of class {} error", node.index, newObject.getClass(), interceptor.index, interceptorObject.getClass(), e);
                    throw e;
                } catch (Throwable e) {
                    this.rootGraph.logger.trace("Intercepting init node {} of class {} with node {} of class {} error", node.index, newObject.getClass(), interceptor.index, interceptorObject.getClass(), e);
                    throw new IllegalStateException("Graph interceptor failed with checked exception for node %s and interceptor %s".formatted(node.type, interceptor.type), e);
                }
            }
            this.tmpArray.set(node.index, newObject);
        }

        private boolean isBranchDependencyNeeded(int index) throws Exception {
            var pending = new ArrayDeque<Integer>();
            var visited = new BitSet(this.rootGraph.draw.size());
            var nodes = this.rootGraph.draw.getNodes();
            pending.add(index);
            while (!pending.isEmpty()) {
                var next = pending.removeFirst();
                if (visited.get(next)) {
                    continue;
                }
                visited.set(next);
                var selection = this.rootGraph.requiredSelections.get(next);
                if (selection != null) {
                    var selected = this.awaitRequiredSelection(selection);
                    if (selected >= 0 && selected != next) {
                        continue;
                    }
                }
                var condition = nodes.get(next).condition();
                if (condition != null && condition.apply(this) instanceof GraphCondition.ConditionResult.Failed) {
                    continue;
                }
                if (this.rootGraph.activationRoots.contains(next)) {
                    return true;
                }
                pending.addAll(this.rootGraph.activationDependents.get(next));
            }
            return false;
        }

        private int awaitRequiredSelection(RequiredSelection selection) throws Exception {
            var result = new CompletableFuture<Integer>();
            var existing = this.selectedNodes.putIfAbsent(selection, result);
            if (existing != null) {
                try {
                    return existing.get();
                } catch (ExecutionException _) {
                    throw new DependencyInitializationFailedException();
                }
            }
            try {
                var selected = this.selectRequiredNode(selection);
                result.complete(selected);
                return selected;
            } catch (RuntimeException | Error failure) {
                result.completeExceptionally(failure);
                throw failure;
            }
        }

        private int selectRequiredNode(RequiredSelection selection) {
            var nodes = this.rootGraph.draw.getNodes();
            var active = selection.consumers().stream().map(nodes::get)
                .anyMatch(node -> node.condition() == null || node.condition().apply(this) instanceof GraphCondition.ConditionResult.Matched);
            if (!active) {
                return -1;
            }
            var failed = new ArrayList<Map.Entry<Node<?>, GraphCondition.ConditionResult.Failed>>();
            var matched = new ArrayList<Map.Entry<Node<?>, GraphCondition.ConditionResult.Matched>>();
            var candidates = selection.candidates();
            var limit = candidates.size() - (selection.fallbackLast() ? 1 : 0);
            var winner = -1;
            for (var i = 0; i < limit; i++) {
                var index = candidates.get(i);
                var node = nodes.get(index);
                var condition = node.condition();
                var result = condition == null ? GraphCondition.ConditionResult.matched("Unconditional candidate") : condition.apply(this);
                if (result instanceof GraphCondition.ConditionResult.Matched match) {
                    matched.add(Map.entry(node, match));
                    winner = index;
                } else if (result instanceof GraphCondition.ConditionResult.Failed failure) {
                    failed.add(Map.entry(node, failure));
                }
            }
            if (matched.size() > 1) {
                throw new MoreThanOneConditionalNodeMatches(matched);
            }
            if (winner == -1 && selection.fallbackLast()) {
                var fallback = nodes.get(candidates.getLast());
                var condition = fallback.condition();
                if (condition == null || condition.apply(this) instanceof GraphCondition.ConditionResult.Matched) {
                    winner = candidates.getLast();
                }
            }
            if (winner == -1) {
                throw new NoneOfConditionalNodeMatches(failed);
            }
            for (var entry : selection.requiredBy().entrySet()) {
                if (entry.getKey() == winner) {
                    continue;
                }
                for (var consumer : entry.getValue()) {
                    var node = nodes.get(consumer);
                    if (node.condition() == null || node.condition().apply(this) instanceof GraphCondition.ConditionResult.Matched) {
                        throw new IllegalStateException("Required dependency " + nodes.get(entry.getKey()) + " of " + node
                            + " is inactive because " + nodes.get(winner) + " was selected");
                    }
                }
            }
            return winner;
        }

        private void deactivate(NodeImpl<?> node, @Nullable Object oldObject, GraphCondition.ConditionResult.Failed failed) {
            if (oldObject != null && !(oldObject instanceof ConditionFailedGraphValue)) {
                synchronized (this) {
                    this.deactivated.set(node.index);
                }
            }
            this.tmpArray.set(node.index, new ConditionFailedGraphValue(failed));
        }

        private boolean retryStoppedRoot(NodeImpl<?> node) {
            if (!(this.rootGraph.objects.get(node.index) instanceof ConditionFailedGraphValue inactive)) {
                return false;
            }
            if (inactive.stoppedForReplacement()) {
                return true;
            }
            var selection = this.rootGraph.requiredSelections.get(node.index);
            if (selection != null && selection.candidates().stream().anyMatch(this::stoppedForReplacement)) {
                return true;
            }
            var peer = this.rootGraph.exclusiveRoots.get(node.index);
            return peer != null && this.stoppedForReplacement(peer);
        }

        private boolean stoppedForReplacement(int index) {
            return this.rootGraph.objects.get(index) instanceof ConditionFailedGraphValue inactive && inactive.stoppedForReplacement();
        }

        private void stopSelectionBranch(int previousIndex) throws Exception {
            var oldObjects = this.rootGraph.objects;
            var active = oldObjects.get(previousIndex);
            if (active == null || active instanceof ConditionFailedGraphValue) {
                return;
            }
            var unusedDependencies = new BitSet(oldObjects.length());
            if (!this.rootGraph.activationEdges.isEmpty()) {
                for (var dependency : transitiveDependencies(this.rootGraph.activationEdges, Set.of(previousIndex))) {
                    var oldDependency = oldObjects.get(dependency);
                    if (this.rootGraph.branchDependencies.contains(dependency) && oldDependency != null
                        && !(oldDependency instanceof ConditionFailedGraphValue) && !this.isBranchDependencyNeeded(dependency)) {
                        unusedDependencies.set(dependency);
                    }
                }
            }
            synchronized (this.selectionReleaseLock) {
                var previous = oldObjects.get(previousIndex);
                if (previous == null || previous instanceof ConditionFailedGraphValue) {
                    return;
                }
                var nodes = this.rootGraph.draw.getNodes();
                var retired = new BitSet(nodes.size());
                retired.set(previousIndex);
                var changed = true;
                while (changed) {
                    changed = false;
                    for (var candidate : nodes) {
                        var node = (NodeImpl<?>) candidate;
                        if (!retired.get(node.index) && oldObjects.get(node.index) != null
                            && !(oldObjects.get(node.index) instanceof ConditionFailedGraphValue)
                            && (node.createDependencies.stream().anyMatch(dep -> retired.get(toImpl(this.rootGraph.draw, dep).index))
                                || node.refreshDependencies.stream().anyMatch(dep -> retired.get(toImpl(this.rootGraph.draw, dep).index)))) {
                            retired.set(node.index);
                            changed = true;
                        }
                    }
                }
                var inactive = new ConditionFailedGraphValue(new GraphCondition.ConditionResult.Failed("Conditional selection retired its previous branch"), true);
                try {
                    this.rootGraph.releaseNodes(oldObjects, retired);
                } finally {
                    retired.stream().forEach(index -> oldObjects.set(index, inactive));
                }
                unusedDependencies.andNot(retired);
                try {
                    this.rootGraph.releaseNodes(oldObjects, unusedDependencies);
                } finally {
                    unusedDependencies.stream().forEach(index -> oldObjects.set(index, inactive));
                }
            }
        }

        private void stopExclusiveRoot(int previousIndex) throws Exception {
            var objects = this.rootGraph.objects;
            var previous = objects.get(previousIndex);
            if (previous == null || previous instanceof ConditionFailedGraphValue) {
                return;
            }
            var previousNode = (NodeImpl<?>) this.rootGraph.draw.getNodes().get(previousIndex);
            var inactive = new ConditionFailedGraphValue(new GraphCondition.ConditionResult.Failed("Exclusive root selected its replacement"), true);
            try {
                this.rootGraph.release(objects, previousNode);
            } catch (Exception | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException("Failed to release exclusive root " + previousNode, e);
            } finally {
                // A failed refresh must never publish a reference to the stopped root again.
                objects.set(previousIndex, inactive);
                this.tmpArray.set(previousIndex, inactive);
            }
        }

        @Override
        public void refresh(Node<?> fromNode) {
            this.rootGraph.refresh(fromNode);
        }

        private static class DependencyInitializationFailedException extends RuntimeException {
            @Override
            public Throwable fillInStackTrace() {
                return this;
            }
        }

        /**
         * Equality only lets a refresh keep the old object. An equals that throws, such as the one of an unresolved
         * HOCON config with an optional substitution, must not fail the whole refresh: the object counts as changed.
         */
        private boolean isUnchanged(Object newObject, @Nullable Object oldObject) {
            try {
                return Objects.equals(newObject, oldObject);
            } catch (RuntimeException e) {
                this.rootGraph.logger.warn("Can't compare refreshed object of {}, treating it as changed", newObject.getClass(), e);
                return false;
            }
        }

        private void initializeNode(NodeImpl<?> node, Lifecycle lifecycle) {
            var index = node.index;
            this.rootGraph.logger.trace("Initializing node {} of class {} cancelled", index, lifecycle.getClass());
            try {
                lifecycle.init();
                this.rootGraph.logger.trace("Node Initializing {} of class {} complete", index, lifecycle.getClass());
            } catch (CancellationException e) {
                this.rootGraph.logger.trace("Node Initializing {} of class {} cancelled", index, lifecycle.getClass());
                throw e;
            } catch (CompletionException ce) {
                this.rootGraph.logger.trace("Node Initializing {} of class {} error", index, lifecycle.getClass(), ce.getCause());
                throw ce;
            } catch (RuntimeException | Error e) {
                this.rootGraph.logger.trace("Node Initializing {} of class {} error", index, lifecycle.getClass(), e);
                throw e;
            } catch (Throwable e) {
                this.rootGraph.logger.trace("Initializing node {} of class {} error", index, lifecycle.getClass(), e);
                throw new IllegalStateException("Lifecycle init failed with checked exception for node %s at index %s".formatted(node.type, index), e);
            }
        }

        private List<Throwable> init(int startFrom) {
            var nodes = this.rootGraph.draw.getNodes();
            var first = this.rootGraph.requiredSelections.keySet().stream().mapToInt(Integer::intValue).min().orElse(startFrom);
            first = Math.min(first, this.rootGraph.branchDependencies.stream().mapToInt(Integer::intValue).min().orElse(startFrom));
            first = Math.min(first, startFrom);
            for (int i = first; i < nodes.size(); i++) {
                // TestKoraAppGraph may access nodes in a weird order so let's predefine futures here
                var node = (NodeImpl<?>) nodes.get(i);
                var future = new CompletableFuture<@Nullable Void>();
                this.inits.set(node.index, future);
            }
            for (int i = first; i < nodes.size(); i++) {
                var node = (NodeImpl<?>) nodes.get(i);
                var future = this.inits.get(node.index);
                Thread.ofVirtual().name("init-node-" + node.index).start(() -> {
                    var startTime = this.debugEnabled ? System.nanoTime() : 0L;
                    try {
                        this.createNode(startFrom, node);
                        if (this.debugEnabled) {
                            var took = System.nanoTime() - startTime;
                            if (took > SLOW_NODE_INIT_THRESHOLD * 1_000_000) {
                                this.rootGraph.logger.debug("Initialized node {} at index {} in {}ms", node.type(), node.index, took / 1_000_000);
                            }
                        }
                        future.complete(null);
                    } catch (Throwable t) {
                        if (this.debugEnabled) {
                            var took = System.nanoTime() - startTime;
                            if (took > SLOW_NODE_INIT_THRESHOLD * 1_000_000) {
                                this.rootGraph.logger.debug("Initialized node {} at index {} in {}ms", node.type(), node.index, took / 1_000_000);
                            }
                        }
                        future.completeExceptionally(t);
                    }
                });
            }
            var errors = new ArrayList<Throwable>();
            var interrupted = false;
            for (var i = first; i < TmpGraph.this.inits.length(); i++) {
                var init = TmpGraph.this.inits.get(i);
                try {
                    // node threads are already running: wait for them even when interrupted, so the caller can release what they created
                    while (true) {
                        try {
                            init.get();
                            break;
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof DependencyInitializationFailedException || e.getCause().getCause() instanceof DependencyInitializationFailedException) {
                        continue;
                    }
                    errors.add(Objects.requireNonNull(e.getCause()));
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
                errors.add(new IllegalStateException("Graph initialization thread was interrupted"));
            }
            return errors;
        }
    }


    private static class TmpValueOf<T> implements ValueOf<T> {
        public volatile Graph tmpGraph;
        private final NodeImpl<? extends T> node;

        private TmpValueOf(NodeImpl<? extends T> node, Graph tmpGraph) {
            this.node = node;
            this.tmpGraph = tmpGraph;
        }

        @Override
        public T get() {
            return this.tmpGraph.get(this.node);
        }
    }

    private static long started() {
        return System.nanoTime();
    }

    private static String tookForLogging(long started) {
        return Duration.ofNanos(System.nanoTime() - started).truncatedTo(ChronoUnit.MILLIS).toString().substring(2).toLowerCase();
    }
}
