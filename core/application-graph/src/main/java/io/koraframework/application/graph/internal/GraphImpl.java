package io.koraframework.application.graph.internal;

import io.koraframework.application.graph.*;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
    private final Set<Integer> refreshListenerNodes = new HashSet<>();

    private volatile AtomicReferenceArray<@Nullable Object> objects;
    private final ReentrantLock initLock = new ReentrantLock();

    public GraphImpl(ApplicationGraphDraw draw) {
        this.draw = draw;
        this.logger = LoggerFactory.getLogger(this.draw.getRoot());
        this.objects = new AtomicReferenceArray<>(this.draw.size());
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

    private record ConditionFailedGraphValue(GraphCondition.ConditionResult.Failed reason) {}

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
        if (value instanceof ConditionFailedGraphValue(GraphCondition.ConditionResult.Failed(var reason))) {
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

        logger.debug("Dependency container refreshing from node {} of class {}...", fromNode.index, this.objects.get(fromNode.index).getClass());
        final long started = logger.isDebugEnabled() ? started() : 0;
        try {
            this.initializeSubgraph(fromNode.index, false);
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

        logger.debug("Dependency container initializing...");
        final long started = started();
        try {
            this.initializeSubgraph(0, true);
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

    private void initializeSubgraph(int startFrom, boolean initial) {
        logger.trace("Materializing graph objects {}", startFrom);
        this.conditionResultsCache.clear();
        // AOT cache training run: a component that fails to initialize must not stop the others,
        // every class that can be loaded should get into the cache
        var tmpGraph = new TmpGraph(this, initial && AotTraining.enabled());
        var errors = tmpGraph.init(startFrom);
        if (tmpGraph.tolerateFailures) {
            tmpGraph.logToleratedFailures(errors);
            errors = List.of();
        }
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
            this.releaseNodes(oldObjects, tmpGraph.initialized);
        } catch (Throwable e) {
            this.logger.warn("Error on releasing temporary objects after init error", e);
        }
        logger.trace("Dependency container refreshed, calling interceptors...");
        for (var refreshListenerNode : this.refreshListenerNodes) {
            if (this.objects.get(refreshListenerNode) instanceof RefreshListener refreshListener) {
                try {
                    refreshListener.graphRefreshed();
                } catch (Exception e) {
                    logger.warn("Exception caught when calling listener.graphRefreshed(), object={}", refreshListener, e);
                }
            }
        }
        this.conditionResultsCache.putAll(tmpGraph.conditionResultsCache);
        tmpGraph.completed(this);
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
        if (object == null) {
            return;
        }
        var i = node.interceptors.listIterator(node.interceptors.size());
        var error = (Throwable) null;
        while (i.hasPrevious()) {
            var interceptorNode = (NodeImpl<? extends GraphInterceptor<T>>) i.previous();
            @SuppressWarnings("unchecked")
            var interceptor = (GraphInterceptor<T>) objects.get(interceptorNode.index);
            if (interceptor == null) {
                // only an AOT training run keeps a node whose interceptor failed to be created
                continue;
            }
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
        private AtomicReferenceArray<@Nullable Object> tmpArray;
        private final Collection<TmpValueOf<?>> newValueOf = new ConcurrentLinkedDeque<>();
        private final Collection<BasePromiseOf<?>> newPromises = new ConcurrentLinkedDeque<>();
        private AtomicReferenceArray<@Nullable CompletableFuture<@Nullable Void>> inits;
        private final BitSet initialized;
        private final boolean debugEnabled;
        private volatile boolean failed = false;
        private final boolean tolerateFailures;
        private final Collection<String> toleratedFailures = new ConcurrentLinkedQueue<>();
        private final Collection<String> skippedNodes = new ConcurrentLinkedQueue<>();
        private final Collection<CompletableFuture<@Nullable Void>> backgroundWork = new ConcurrentLinkedQueue<>();
        private final long stageTimeoutMillis = AotTraining.stageTimeout().toMillis();
        @Nullable
        public volatile GraphImpl delegate;

        private TmpGraph(GraphImpl rootGraph, boolean tolerateFailures) {
            this.rootGraph = rootGraph;
            this.tolerateFailures = tolerateFailures;
            this.tmpArray = new AtomicReferenceArray<>(this.rootGraph.objects.length());
            for (int i = 0; i < this.rootGraph.objects.length(); i++) {
                this.tmpArray.set(i, this.rootGraph.objects.get(i));
            }
            this.inits = new AtomicReferenceArray<>(this.tmpArray.length());
            this.initialized = new BitSet(this.tmpArray.length());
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

        /**
         * Components can keep this graph, everything is delegated to the root graph from now on, so objects of this generation should not be retained by it.
         */
        private void completed(GraphImpl graph) {
            this.delegate = graph;
            this.tmpArray = new AtomicReferenceArray<>(0);
            this.inits = new AtomicReferenceArray<>(0);
            this.newValueOf.clear();
            this.newPromises.clear();
            this.conditionResultsCache.clear();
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
                try {
                    var init = this.inits.get(toImpl(rootGraph.draw, interceptorNode).index);
                    if (init != null) {
                        init.get();
                    }
                } catch (ExecutionException _) {
                    if (!this.tolerateFailures) {
                        throw new DependencyInitializationFailedException();
                    }
                }
            }
            if (this.failed && !this.tolerateFailures) {
                // the whole initialization is going to be rolled back, so nothing else should be started
                throw new DependencyInitializationFailedException();
            }
            if (oldObject != null && node.index != startFrom) {
                var dependencyChanged = false;
                for (var dependency : node.refreshDependencies) {
                    if (this.isDependencyChanged(dependency)) {
                        dependencyChanged = true;
                        break;
                    }
                }
                for (var dependency : node.interceptors) {
                    if (this.isDependencyChanged(dependency)) {
                        dependencyChanged = true;
                        break;
                    }
                }
                if (!dependencyChanged) {
                    return;
                }
            }
            if (node.condition() != null) {
                switch (node.condition().apply(this)) {
                    case GraphCondition.ConditionResult.Matched _ -> {}
                    case GraphCondition.ConditionResult.Failed failed -> {
                        this.rootGraph.logger.trace("Creating node {} canceled: {}", node.index, failed.reason());
                        this.tmpArray.set(node.index, new ConditionFailedGraphValue(failed));
                        if (oldObject != null) {
                            // the object created before the condition failed has to be released
                            synchronized (TmpGraph.this) {
                                this.initialized.set(node.index);
                            }
                        }
                        return;
                    }
                }
            }


            if (this.rootGraph.logger.isTraceEnabled()) {
                var dependenciesStr = node.createDependencies.stream().map(Node::toString).collect(Collectors.joining(",", "[", "]"));
                this.rootGraph.logger.trace("Creating node {}, dependencies {}", node.index, dependenciesStr);
            }

            var newObject = Objects.requireNonNull(node.factory.get(this));
            if (this.isUnchanged(newObject, oldObject)) {
                if (newObject instanceof Lifecycle lifecycle) {
                    lifecycle.release();
                } else if (newObject instanceof AutoCloseable closeable) {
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
                if (this.tolerateFailures) {
                    try {
                        this.initializeNode(node, lifecycle);
                    } catch (RuntimeException | Error e) {
                        this.tolerate(node, "init", e);
                    }
                } else {
                    this.initializeNode(node, lifecycle);
                }
            }
            for (var interceptorNode : node.interceptors) {
                var interceptor = (NodeImpl<? extends GraphInterceptor<T>>) interceptorNode;
                if (this.tolerateFailures && this.tmpArray.get(interceptor.index) == null) {
                    // the interceptor failed to be created, the failure is already reported for its own node
                    continue;
                }
                var interceptorObject = (GraphInterceptor<T>) this.get(interceptor);
                // todo handle somehow errors on that stage?
                this.rootGraph.logger.trace("Intercepting init node {} of class {} with node {} of class {}", node.index, newObject.getClass(), interceptor.index, interceptorObject.getClass());
                try {
                    var intercepted = interceptorObject.afterInit(newObject);
                    this.rootGraph.logger.trace("Intercepting init node {} of class {} with node {} of class {} complete", node.index, newObject.getClass(), interceptor.index, interceptorObject.getClass());
                    newObject = intercepted;
                } catch (RuntimeException | Error e) {
                    this.rootGraph.logger.trace("Intercepting init node {} of class {} with node {} of class {} error", node.index, newObject.getClass(), interceptor.index, interceptorObject.getClass(), e);
                    if (!this.tolerateFailures) {
                        throw e;
                    }
                    this.tolerate(node, "interceptor " + interceptorObject.getClass().getName(), e);
                } catch (Throwable e) {
                    this.rootGraph.logger.trace("Intercepting init node {} of class {} with node {} of class {} error", node.index, newObject.getClass(), interceptor.index, interceptorObject.getClass(), e);
                    var error = new IllegalStateException("Graph interceptor failed with checked exception for node %s and interceptor %s".formatted(node.type, interceptor.type), e);
                    if (!this.tolerateFailures) {
                        throw error;
                    }
                    this.tolerate(node, "interceptor " + interceptorObject.getClass().getName(), error);
                }
            }
            this.tmpArray.set(node.index, newObject);
        }

        /**
         * Values are compared directly: a node whose condition failed has no value to get, and it stays unchanged if the condition is still failed.
         */
        private boolean isDependencyChanged(Node<?> dependency) {
            var index = toImpl(this.rootGraph.draw, dependency).index;
            this.awaitInit(index, dependency);
            var oldValue = this.rootGraph.objects.get(index);
            var newValue = this.tmpArray.get(index);
            if (oldValue instanceof ConditionFailedGraphValue && newValue instanceof ConditionFailedGraphValue) {
                return false;
            }
            return oldValue != newValue; // ref equals is intended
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

        /**
         * The object stays in the graph as it is: its dependents are still created and initialized, and it is released on exit.
         */
        private void tolerate(NodeImpl<?> node, String stage, Throwable error) {
            if (error instanceof VirtualMachineError vmError) {
                throw vmError;
            }
            this.rootGraph.logger.warn("AOT training: {} of node {} at index {} failed, the node is kept and the initialization goes on", stage, node.type(), node.index, error);
            this.toleratedFailures.add("%s of %s: %s".formatted(stage, node.type(), error));
        }

        private void logToleratedFailures(List<Throwable> creationErrors) {
            if (this.toleratedFailures.isEmpty() && creationErrors.isEmpty() && this.skippedNodes.isEmpty()) {
                this.rootGraph.logger.info("AOT training: every node of the graph is initialized");
                return;
            }
            var report = new StringBuilder();
            for (var failure : this.toleratedFailures) {
                report.append("\n  kept after failed ").append(failure);
            }
            for (var error : creationErrors) {
                report.append("\n  not created: ").append(error);
            }
            for (var skipped : this.skippedNodes) {
                report.append("\n  skipped, a dependency is not created: ").append(skipped);
            }
            this.rootGraph.logger.warn("AOT training: {} nodes kept after a failure, {} not created, {} skipped because of them:{}",
                this.toleratedFailures.size(), creationErrors.size(), this.skippedNodes.size(), report);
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
            for (int i = startFrom; i < nodes.size(); i++) {
                // TestKoraAppGraph may access nodes in a weird order so let's predefine futures here
                var node = (NodeImpl<?>) nodes.get(i);
                var future = new CompletableFuture<@Nullable Void>();
                this.inits.set(node.index, future);
            }
            for (int i = startFrom; i < nodes.size(); i++) {
                var node = (NodeImpl<?>) nodes.get(i);
                var future = this.inits.get(node.index);
                Thread.ofVirtual().name("init-node-" + node.index).start(() -> {
                    var startTime = this.debugEnabled ? System.nanoTime() : 0L;
                    try {
                        if (this.tolerateFailures) {
                            this.createNodeWithDeadline(startFrom, node);
                        } else {
                            this.createNode(startFrom, node);
                        }
                        if (this.debugEnabled) {
                            var took = System.nanoTime() - startTime;
                            if (took > SLOW_NODE_INIT_THRESHOLD * 1_000_000) {
                                this.rootGraph.logger.debug("Initialized node {} at index {} in {}ms", node.type(), node.index, took / 1_000_000);
                            }
                        }
                        future.complete(null);
                    } catch (Throwable t) {
                        this.failed = true;
                        if (this.tolerateFailures && !(t instanceof DependencyInitializationFailedException)) {
                            this.rootGraph.logger.warn("AOT training: node {} at index {} failed to be created, its dependents are skipped", node.type(), node.index, t);
                        }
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
            for (var i = startFrom; i < TmpGraph.this.inits.length(); i++) {
                var init = TmpGraph.this.inits.get(i);
                try {
                    init.get();
                } catch (InterruptedException e) {
                    throw new IllegalStateException("Graph initialization thread was interrupted", e);
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof DependencyInitializationFailedException || e.getCause().getCause() instanceof DependencyInitializationFailedException) {
                        if (this.tolerateFailures) {
                            this.skippedNodes.add(nodes.get(i).type().toString());
                        }
                        continue;
                    }
                    errors.add(Objects.requireNonNull(e.getCause()));
                }
            }
            if (this.tolerateFailures) {
                this.awaitBackgroundWork();
            }
            return errors;
        }

        /**
         * A training run waits for the own work of a node, counted from the moment its dependencies are ready, no longer
         * than {@link AotTraining#stageTimeout()}: a client waiting for its connect timeout must not hold the whole run.
         * A node that is already created by then is handed to its dependents, its init and interceptors go on in the background.
         */
        private void createNodeWithDeadline(int startFrom, NodeImpl<?> node) throws Exception {
            for (var dependency : node.createDependencies) {
                this.awaitQuietly(dependency);
            }
            for (var interceptor : node.interceptors) {
                this.awaitQuietly(interceptor);
            }
            var work = new CompletableFuture<@Nullable Void>();
            this.backgroundWork.add(work);
            Thread.ofVirtual().name("init-node-" + node.index + "-work").start(() -> {
                try {
                    this.createNode(startFrom, node);
                    work.complete(null);
                } catch (Throwable t) {
                    work.completeExceptionally(t);
                }
            });
            try {
                work.get(this.stageTimeoutMillis, TimeUnit.MILLISECONDS);
            } catch (ExecutionException e) {
                switch (e.getCause()) {
                    case Exception ex -> throw ex;
                    case Error err -> throw err;
                    default -> throw e;
                }
            } catch (TimeoutException e) {
                if (this.tmpArray.get(node.index) == null) {
                    throw new IllegalStateException("AOT training: node %s at index %s is not created in %sms".formatted(node.type(), node.index, this.stageTimeoutMillis));
                }
                this.rootGraph.logger.warn("AOT training: node {} at index {} is not initialized in {}ms, its dependents go on and its init continues in the background",
                    node.type(), node.index, this.stageTimeoutMillis);
                this.toleratedFailures.add("init of %s: not finished in %sms".formatted(node.type(), this.stageTimeoutMillis));
            }
        }

        private void awaitQuietly(Node<?> node) {
            var init = this.inits.get(toImpl(this.rootGraph.draw, node).index);
            if (init == null) {
                return;
            }
            try {
                init.get();
            } catch (ExecutionException _) {
                // createNode reports a failed dependency
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        /**
         * Work left in the background still loads classes worth caching, it gets one more timeout before the run exits.
         */
        private void awaitBackgroundWork() {
            try {
                CompletableFuture.allOf(this.backgroundWork.toArray(CompletableFuture[]::new)).get(this.stageTimeoutMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException _) {
                var running = this.backgroundWork.stream().filter(w -> !w.isDone()).count();
                this.rootGraph.logger.warn("AOT training: {} nodes are still initializing in the background, the run exits without them", running);
            } catch (ExecutionException _) {
                // every failure is already reported for its node
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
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
