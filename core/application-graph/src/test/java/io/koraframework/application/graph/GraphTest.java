package io.koraframework.application.graph;


import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.koraframework.application.graph.exception.MoreThanOneConditionalNodeMatches;
import io.koraframework.application.graph.exception.NoneOfConditionalNodeMatches;
import io.koraframework.application.graph.internal.NodeImpl;
import org.assertj.core.api.Assertions;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GraphTest {
    private static final Class<?> TAG = null;

    static {
        if (LoggerFactory.getLogger(ReferenceGraph.class) instanceof Logger log) {
            log.setLevel(Level.OFF);
        }
        if (LoggerFactory.getLogger("io.koraframework") instanceof Logger log) {
            log.setLevel(Level.OFF);
        }
    }

    @Test
    void objectsCreated() {
        var graph = ReferenceGraph.graph();

        assertThat(graph.root()).isNotNull();
        assertThat(graph.object1()).isNotNull();
        assertThat(graph.object2()).isNotNull();
        assertThat(graph.object3()).isNotNull();
        assertThat(graph.object4()).isNotNull();
        assertThat(graph.object5()).isNotNull();
    }

    @Test
    void initOrderIsCorrect() {
        var graph = ReferenceGraph.graph();

        graph.root()
            .verifyInitialized();

        graph.object1()
            .verifyInitialized()
            .verifyInitializedAfter(graph.root());

        graph.object2()
            .verifyInitialized()
            .verifyInitializedAfter(graph.root());

        graph.object3()
            .verifyInitialized()
            .verifyInitializedAfter(graph.object1());

        graph.object4()
            .verifyInitialized()
            .verifyInitializedAfter(graph.object1())
            .verifyInitializedAfter(graph.object2());

        graph.object5()
            .verifyInitialized()
            .verifyInitializedAfter(graph.object2());
    }

    @Test
    void refreshRefreshesObject() {
        var graph = ReferenceGraph.graph();
        var oldValue = graph.object5();

        graph.refresh(graph.node5());
        var newValue = graph.object5();

        assertThat(newValue).isNotSameAs(oldValue);
        newValue.verifyInitialized();
        oldValue.verifyReleased();
        graph.factory5().verifyCount(2);
    }

    @Test
    void refreshRefreshesDependentObject() {
        var graph = ReferenceGraph.graph();
        var oldObject3 = graph.object3();
        var oldObject4 = graph.object4();

        graph.refresh(graph.node1());
        var newObject3 = graph.object3();
        var newObject4 = graph.object4();

        assertThat(newObject3).isNotSameAs(oldObject3);
        newObject3.verifyInitialized();
        oldObject3.verifyReleased();
        graph.factory3().verifyCount(2);

        assertThat(newObject4).isNotSameAs(oldObject4);
        newObject4.verifyInitialized();
        oldObject4.verifyReleased();
        graph.factory4().verifyCount(2);
    }

    @Test
    void refreshWithSameObjectIsNoop() {
        var graph = ReferenceGraph.graph();
        var oldObject3 = graph.object3();
        var oldObject4 = graph.object4();

        graph.factory1().nextIsSame();
        graph.refresh(graph.node1());
        var newObject3 = graph.object3();
        var newObject4 = graph.object4();

        graph.object1().verifyNotReleased();

        assertThat(newObject3).isSameAs(oldObject3);
        graph.factory3().verifyCount(1);

        assertThat(newObject4).isSameAs(oldObject4);
        graph.factory4().verifyCount(1);
    }

    @Test
    void refreshKeepsObjectsThatDependOnNothing() {
        var graph = ReferenceGraph.graph();
        var oldInterceptor = graph.interceptor1();

        graph.refresh(graph.node1());

        assertThat(graph.interceptor1()).isSameAs(oldInterceptor);
        graph.interceptor1Factory().verifyCount(1);
        oldInterceptor.verifyNotReleased();
    }

    @Test
    void refreshDoesntAffectDependentObjectWithValueOf() {
        var graph = ReferenceGraph.graph();
        var oldObject4 = graph.object4();

        graph.refresh(graph.node2());
        var newObject4 = graph.object4();

        assertThat(newObject4).isSameAs(oldObject4);
        graph.factory4().verifyCount(1);
    }

    @Test
    void refreshWithInitExceptionThrowsException() {
        var graph = ReferenceGraph.graph();

        graph.object5Factory.nextIsInitError();

        assertThatThrownBy(() -> graph.refresh(graph.node2()));
    }

    @Test
    void refreshThatCreatesNothingReportsOnlyItsOwnError() {
        var graph = ReferenceGraph.graph();
        var log = (Logger) LoggerFactory.getLogger(ReferenceGraph.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        log.addAppender(events);
        var oldLevel = log.getLevel();
        log.setLevel(Level.WARN);

        try {
            graph.factory5().nextIsCreateError();

            assertThatThrownBy(() -> graph.refresh(graph.node5()))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("mock");
            assertThat(events.list).noneMatch(event -> event.getLevel() == Level.WARN);
        } finally {
            log.setLevel(oldLevel);
            log.detachAppender(events);
        }
    }

    @Test
    void refreshWithInitExceptionReleasesCreatedObjects() {
        var graph = ReferenceGraph.graph();

        graph.object5Factory.nextIsInitError();

        try {
            graph.refresh(graph.node2());
        } catch (Exception e) {}

        graph.factory5().lastCreated().verifyInitialized();
        graph.factory2().lastCreated().verifyInitialized();
        graph.factory2().lastCreated().verifyReleased();
    }

    @Test
    void refreshWithInitExceptionDoesntAffectGraph() {
        var graph = ReferenceGraph.graph();
        var oldRoot = graph.root();
        var oldObject1 = graph.object1();
        var oldObject2 = graph.object2();
        var oldObject3 = graph.object3();
        var oldObject4 = graph.object4();
        var oldObject5 = graph.object5();

        graph.object5Factory.nextIsInitError();

        try {
            graph.refresh(graph.node2());
        } catch (Exception e) {}

        graph.factory2().verifyCount(2);
        graph.factory5().verifyCount(2);

        graph.root().verifyNotReleased();
        graph.object1().verifyNotReleased();
        graph.object2().verifyNotReleased();
        graph.object3().verifyNotReleased();
        graph.object4().verifyNotReleased();
        graph.object5().verifyNotReleased();

        assertThat(oldRoot).isSameAs(graph.root());
        assertThat(oldObject1).isSameAs(graph.object1());
        assertThat(oldObject2).isSameAs(graph.object2());
        assertThat(oldObject3).isSameAs(graph.object3());
        assertThat(oldObject4).isSameAs(graph.object4());
        assertThat(oldObject5).isSameAs(graph.object5());
    }

    @Test
    void releaseOrderIsCorrect() {
        var graph = ReferenceGraph.graph();
        graph.release();

        graph.object5()
            .verifyReleased();
        graph.object4()
            .verifyReleased();
        graph.object3()
            .verifyReleased();
        graph.object2()
            .verifyReleased()
            .verifyReleasedAfter(graph.object4())
            .verifyReleasedAfter(graph.object5());
        graph.object1()
            .verifyReleased()
            .verifyReleasedAfter(graph.object3())
            .verifyReleasedAfter(graph.object4());
        graph.root()
            .verifyReleased()
            .verifyReleasedAfter(graph.object1())
            .verifyReleasedAfter(graph.object2());
    }

    @Test
    void releaseWithReleaseExceptionThrowsException() {
        var graph = ReferenceGraph.graph();

        graph.factory5().nextIsReleaseError();
        graph.refresh(graph.node5());

        assertThatThrownBy(graph::release);
    }

    @Test
    void valueOfAlwaysPointsOnTheCurrentObject() {
        var graph = ReferenceGraph.graph();

        var value1 = graph.graph.valueOf(graph.node1());
        var currentObject = graph.object1();
        assertThat(value1.get()).isSameAs(currentObject);

        graph.refresh(graph.node1());
        currentObject = graph.object1();
        assertThat(value1.get()).isSameAs(currentObject);

        graph.refresh(graph.node1());
        currentObject = graph.object1();
        assertThat(value1.get()).isSameAs(currentObject);

        graph.refresh(graph.node1());
        currentObject = graph.object1();
        assertThat(value1.get()).isSameAs(currentObject);
    }

    @Test
    void valueOfRefreshLeadsToRefresh() {
        var graph = ReferenceGraph.graph();

        var value1 = graph.graph.valueOf(graph.node1());
        var oldObject1 = graph.object1();

        graph.graph.refresh(graph.node1());

        assertThat(oldObject1).isNotSameAs(graph.object1());
    }

    @Test
    void interceptorCalledAfterInitAndBeforeDependentObjectCreated() {
        var graph = ReferenceGraph.graph();

        graph.object2().verifyInitialized();
        graph.object2().verifyInitializedAfter(graph.interceptor1());
        graph.object2().verifyInitIntercepted();
        assertThat(graph.object5().initTime).isGreaterThan(graph.object2().interceptInitTime);
    }

    @Test
    void interceptorCalledBeforeReleaseAndAfterDependentObjectReleased() {
        var graph = ReferenceGraph.graph();
        graph.release();

        graph.object2().verifyReleased();
        graph.interceptor1().verifyReleasedAfter(graph.object2());
        graph.object2().verifyReleaseIntercepted();
        graph.object2().verifyReleasedAfter(graph.object5());
        var release5 = graph.object5().releaseTime;
        var interceptRelease2 = graph.object2().interceptReleaseTime;
        var release2 = graph.object2().releaseTime;


        assertThat(interceptRelease2).isLessThan(release2);
        assertThat(release5).isLessThan(release2);
        assertThat(release5).isLessThan(interceptRelease2);
    }

    @Test
    void interceptorRefreshRefreshesInterceptedNodes() {
        var graph = ReferenceGraph.graph();

        var oldObject2 = graph.object2();

        graph.refresh(graph.interceptor1Node());
        var newObject2 = graph.object2();

        assertThat(newObject2).isNotSameAs(oldObject2);
        newObject2.verifyInitialized();
        newObject2.verifyInitIntercepted();
        oldObject2.verifyReleased();
        oldObject2.verifyReleaseIntercepted();
        graph.factory2().verifyCount(2);
        graph.interceptor1Factory().verifyCount(2);
    }

    @Test
    void interceptorInitErrorLeadsToInitError() {
        var graph = ReferenceGraph.graph();
        graph.interceptor1Factory.nextIsInterceptInitError();

        assertThatThrownBy(() -> graph.refresh(graph.interceptor1Node()));
    }

    @Test
    @Disabled("we should fix this")
    void interceptorInitErrorLeadsToReleaseWithoutInterceptor() {
        var graph = ReferenceGraph.graph();
        graph.interceptor1Factory.nextIsInterceptInitError();

        try {
            graph.refresh(graph.interceptor1Node());
        } catch (Exception ignore) {}

        graph.object2().verifyReleaseNotIntercepted();
    }

    @Test
    void interceptorReleaseErrorLeadsToReleaseError() {
        var graph = ReferenceGraph.graph();
        graph.interceptor1Factory.nextIsInterceptReleaseError();

        graph.refresh(graph.interceptor1Node());

        assertThatThrownBy(graph::release);
    }

    @Test
    void initWithErrorReleasesGraph() {
        var g = ReferenceGraph.graph();
        var draw = g.draw;
        g.object5Factory.nextIsInitError();

        assertThatThrownBy(() -> draw.init())
            .isExactlyInstanceOf(RuntimeException.class)
            .hasMessage("mock");

    }

    @Test
    void graphRefreshCallsRefreshListeners() {
        var graph = ReferenceGraph.graph();

        var object2 = graph.object2();
        var beforeRefresh = graph.absoluteTime.getAndIncrement();

        graph.graph.refresh(graph.node4());

        assertThat(object2.refreshTime).isGreaterThan(beforeRefresh);
    }

    @Test
    void subgraphTest() {
        var graph = ReferenceGraph.graph();
        var subgraphDraw = graph.draw.subgraph(List.of(), List.of(graph.object4Node));
        assertThat(subgraphDraw.getNodes()).hasSize(5);
        var subgraph = subgraphDraw.init();
    }

    @Test
    void conditionalNodeInSubgraphAndCopy() {
        for (var matched : List.of(true, false)) {
            var draw = new ApplicationGraphDraw(GraphTest.class);
            var conditionNode = draw.addNode(GraphCondition.class, null, null, List.of(), List.of(), List.of(),
                g -> (GraphCondition) () -> matched
                    ? GraphCondition.ConditionResult.matched("on")
                    : GraphCondition.ConditionResult.failed("off"));
            var conditionalNode = draw.addNode(String.class, null, g -> g.condition(conditionNode).eval(),
                List.of(conditionNode), List.of(conditionNode), List.of(), g -> "value");

            for (var derived : List.of(draw.subgraph(List.of(), List.of(conditionalNode)), draw.copy())) {
                var node = derived.getNodes().stream().filter(n -> n.type() == String.class).findFirst().orElseThrow();
                var graph = derived.init();
                if (matched) {
                    assertThat(graph.get(node)).isEqualTo("value");
                } else {
                    assertThatThrownBy(() -> graph.get(node))
                        .hasMessage("Graph node value was not initialized because condition failed: off");
                }
            }
        }
    }

    @Test
    void refreshUpdatesReasonOfStillFailedCondition() {
        var draw = new ApplicationGraphDraw(GraphTest.class);
        var version = new AtomicInteger(0);
        var configNode = draw.addNode(Integer.class, null, null, List.of(), List.of(), List.of(), _ -> version.incrementAndGet());
        var conditionNode = draw.addNode(GraphCondition.class, null, null, List.of(configNode), List.of(configNode), List.of(), g -> {
            var config = g.get(configNode);
            return (GraphCondition) () -> GraphCondition.ConditionResult.failed("config " + config);
        });
        var conditionalNode = draw.addNode(String.class, null, g -> g.condition(conditionNode).eval(),
            List.of(conditionNode), List.of(conditionNode), List.of(), _ -> "value");
        var graph = draw.init();

        graph.refresh(configNode);

        assertThatThrownBy(() -> graph.get(conditionalNode))
            .hasMessage("Graph node value was not initialized because condition failed: config 2");
    }

    @Test
    void sharedObjectIsReleasedWhenConditionOfItsLastHolderFails() throws Exception {
        var draw = new ApplicationGraphDraw(GraphTest.class);
        var version = new AtomicInteger(0);
        var released = new AtomicInteger(0);
        var shared = (AutoCloseable) released::incrementAndGet;
        var configNode = draw.addNode(Integer.class, null, null, List.of(), List.of(), List.of(), _ -> version.incrementAndGet());
        for (var lastVersion : List.of(1, 2)) {
            var conditionNode = draw.addNode(GraphCondition.class, null, null, List.of(configNode), List.of(configNode), List.of(), g -> {
                var config = g.get(configNode);
                return (GraphCondition) () -> config <= lastVersion
                    ? GraphCondition.ConditionResult.matched("on")
                    : GraphCondition.ConditionResult.failed("off");
            });
            draw.addNode(AutoCloseable.class, null, g -> g.condition(conditionNode).eval(),
                List.of(conditionNode), List.of(conditionNode), List.of(), _ -> shared);
        }
        var graph = draw.init();

        graph.refresh(configNode);
        assertThat(released).hasValue(0);

        graph.refresh(configNode);
        assertThat(released).hasValue(1);

        graph.release();
        assertThat(released).hasValue(1);
    }

    @Test
    void sharedObjectReplacedWhenConditionOfItsAliasFailsIsReleasedOnceAfterItsUsers() {
        for (var wrapped : List.of(false, true)) {
            var graph = new SharedPoolGraph(false, wrapped);

            graph.refresh();

            assertThat(graph.pools).extracting(Pool::closed).containsExactly(1, 0);
            assertThat(graph.releasedUsers).containsExactlyInAnyOrder("server, pool closed: false", "feature, pool closed: false");
        }
    }

    @Test
    void sharedObjectOfOwnerAndAliasSwitchedOffTogetherIsReleasedOnceAfterItsUsers() {
        for (var wrapped : List.of(false, true)) {
            var graph = new SharedPoolGraph(true, wrapped);

            graph.refresh();

            assertThat(graph.pools).extracting(Pool::closed).containsExactly(1);
            assertThat(graph.releasedUsers).containsExactlyInAnyOrder("server, pool closed: false", "feature, pool closed: false");
        }
    }

    @Test
    void refreshReleasesOldObjectsWhenWrappedValueThrows() {
        var draw = new ApplicationGraphDraw(GraphTest.class);
        var version = new AtomicInteger(0);
        var released = new ConcurrentLinkedDeque<String>();
        var configNode = draw.addNode(Integer.class, null, null, List.of(), List.of(), List.of(), _ -> version.incrementAndGet());
        var conditionNode = addFirstVersionCondition(draw, configNode);
        draw.addNode(Wrapped.class, null, null, List.of(), List.of(), List.of(), _ -> (Wrapped<Object>) () -> {
            throw new AssertionError("no value");
        });
        draw.addNode(AutoCloseable.class, null, null, List.of(configNode), List.of(configNode), List.of(),
            _ -> (AutoCloseable) () -> released.add("replaced"));
        draw.addNode(AutoCloseable.class, null, g -> g.condition(conditionNode).eval(), List.of(conditionNode), List.of(conditionNode), List.of(),
            _ -> (AutoCloseable) () -> released.add("switched off"));
        var graph = draw.init();

        graph.refresh(configNode);

        assertThat(released).containsExactlyInAnyOrder("replaced", "switched off");
    }

    @Test
    void replaceNodeTest() throws Exception {
        var graph = ReferenceGraph.graph();
        var draw = graph.draw.copy();
        var mock = Mockito.mock(TestObject.class);
        mock.initTime = -1;
        mock.interceptInitTime = -1;
        mock.interceptReleaseTime = -1;
        mock.releaseTime = -1;
        mock.refreshTime = -1;


        @SuppressWarnings("unchecked")
        var nodeToReplace = (Node<TestObject>) draw.getNodes().get(graph.draw.getNodes().indexOf(graph.object2Node));
        draw.replaceNodeKeepDependencies(nodeToReplace, g -> mock);
        var newGraph = draw.init();

        @SuppressWarnings("unchecked")
        var object5Node = (Node<TestObject>) draw.getNodes().stream()
            .filter(n -> ((NodeImpl<TestObject>) n).factory instanceof ApplicationGraphDraw.ReplacedGraphFactory<? extends TestObject> f && f.node.factory == graph.object5Factory)
            .findFirst()
            .get();

        Mockito.verify(mock).init();
        var o5 = newGraph.get(object5Node);
        assertThat(o5.dependencies.get(0)).isSameAs(mock);
        newGraph.release();
    }

    @Test
    void testRefreshWithTwoPathes() {
        var draw = new ApplicationGraphDraw(GraphTest.class);

        var object1 = new AtomicReference<>("");
        var object2 = new AtomicReference<>("");
        var object3 = new AtomicReference<>("");
        var object4 = new AtomicReference<>("");
        var counter = new AtomicInteger(0);

        var n1 = draw.addNode(TestObject.class, null, null, List.of(), List.of(), List.of(), _ -> "");
        var n2 = draw.addNode(TestObject.class, null, null, List.of(n1), List.of(n1), List.of(), _ -> object2.get());
        var n3 = draw.addNode(TestObject.class, null, null, List.of(n1), List.of(n1), List.of(), _ -> object3.get());
        var n4 = draw.addNode(TestObject.class, null, null, List.of(n2, n3), List.of(n2, n3), List.of(), _ -> object4.get());
        var n5 = draw.addNode(TestObject.class, null, null, List.of(n4), List.of(n4), List.of(), _ -> counter.incrementAndGet());

        var graph = draw.init();

        graph.refresh(n1);
        assertThat(counter).hasValue(1);
        graph.refresh(n2);
        assertThat(counter).hasValue(1);
        graph.refresh(n3);
        assertThat(counter).hasValue(1);

        object2.set("1");
        object4.set("1");
        graph.refresh(n2);
        assertThat(counter).hasValue(2);
    }


    @Test
    void refreshTreatsThrowingEqualsAsChanged() {
        var draw = new ApplicationGraphDraw(GraphTest.class);
        var created = new AtomicInteger(0);
        var n1 = draw.addNode(Object.class, null, null, List.of(), List.of(), List.of(), _ -> new UncomparableObject());
        var n2 = draw.addNode(Object.class, null, null, List.of(n1), List.of(n1), List.of(), _ -> created.incrementAndGet());
        var graph = draw.init();

        graph.refresh(n1);

        assertThat(created).hasValue(2);
    }

    /**
     * Like an unresolved {@code com.typesafe.config.Config}: its equals throws on an unresolved substitution.
     */
    static final class UncomparableObject {
        @Override
        public boolean equals(Object obj) {
            throw new IllegalStateException("not comparable");
        }

        @Override
        public int hashCode() {
            return 0;
        }
    }

    static class NodeConditionImpl implements GraphCondition {
        private final GraphCondition.ConditionResult conditionResult;

        NodeConditionImpl(GraphCondition.ConditionResult conditionResult) {this.conditionResult = conditionResult;}

        @Override
        public GraphCondition.ConditionResult eval() {
            return conditionResult;
        }

        @Override
        public String toString() {
            return "test condition";
        }
    }

    @Test
    void conditionalComponentWorksWithExactlyOneMatch() throws Exception {
        var draw = new ApplicationGraphDraw(GraphTest.class);
        var matched = draw.addNode(GraphCondition.class, null, null, List.of(), List.of(), List.of(), g -> new NodeConditionImpl(GraphCondition.ConditionResult.matched("test")));
        var failed = draw.addNode(GraphCondition.class, null, null, List.of(), List.of(), List.of(), g -> new NodeConditionImpl(GraphCondition.ConditionResult.failed("test")));
        var candidate1 = draw.addNode(String.class, null, g -> g.condition(matched).eval(), List.of(matched), List.of(matched), List.of(), g -> "");
        var candidate2 = draw.addNode(String.class, null, g -> g.condition(failed).eval(), List.of(failed), List.of(failed), List.of(), g -> "");
        var candidate3 = draw.addNode(String.class, null, g -> g.condition(failed).eval(), List.of(failed), List.of(failed), List.of(), g -> "");
        draw.addNode(
            String.class,
            null,
            null,
            List.of(candidate1, candidate2, candidate3),
            List.of(),
            List.of(),
            g -> g.getOneOf(NodeWithMapper.node(candidate1), NodeWithMapper.node(candidate2), NodeWithMapper.node(candidate3))
        );

        draw.init().release();
    }

    @Test
    void conditionalComponentFailsWithMoreThanOneMatch() throws Exception {
        var draw = new ApplicationGraphDraw(GraphTest.class);
        var matched = draw.addNode(GraphCondition.class, null, null, List.of(), List.of(), List.of(), g -> new NodeConditionImpl(GraphCondition.ConditionResult.matched("condition matched")));
        var failed = draw.addNode(GraphCondition.class, null, null, List.of(), List.of(), List.of(), g -> new NodeConditionImpl(GraphCondition.ConditionResult.failed("condition failed")));
        var candidate1 = draw.addNode(String.class, null, g -> g.condition(matched).eval(), List.of(matched), List.of(matched), List.of(), g -> "");
        var candidate2 = draw.addNode(String.class, null, g -> g.condition(matched).eval(), List.of(matched), List.of(failed), List.of(), g -> "");
        var candidate3 = draw.addNode(String.class, null, g -> g.condition(failed).eval(), List.of(failed), List.of(failed), List.of(), g -> "");
        draw.addNode(
            String.class,
            null,
            null,
            List.of(candidate1, candidate2, candidate3),
            List.of(),
            List.of(),
            g -> g.getOneOf(NodeWithMapper.node(candidate1), NodeWithMapper.node(candidate2), NodeWithMapper.node(candidate3))
        );

        assertThatThrownBy(draw::init)
            .isExactlyInstanceOf(MoreThanOneConditionalNodeMatches.class)
            .hasMessage("""
                More than one conditional candidates was created:
                - node [#2] class java.lang.String (1 dependencies):
                    condition matched
                - node [#3] class java.lang.String (1 dependencies):
                    condition matched
                """);
    }

    @Test
    void conditionalComponentFailsWithZero() throws Exception {
        var draw = new ApplicationGraphDraw(GraphTest.class);
        var failed = draw.addNode(GraphCondition.class, null, null, List.of(), List.of(), List.of(), g -> new NodeConditionImpl(GraphCondition.ConditionResult.failed("condition failed")));
        var candidate1 = draw.addNode(String.class, null, g -> g.condition(failed).eval(), List.of(failed), List.of(failed), List.of(), g -> "");
        var candidate2 = draw.addNode(String.class, null, g -> g.condition(failed).eval(), List.of(failed), List.of(failed), List.of(), g -> "");
        var candidate3 = draw.addNode(String.class, null, g -> g.condition(failed).eval(), List.of(failed), List.of(failed), List.of(), g -> "");
        draw.addNode(
            String.class,
            null,
            null,
            List.of(candidate1, candidate2, candidate3),
            List.of(),
            List.of(),
            g -> g.getOneOf(NodeWithMapper.node(candidate1), NodeWithMapper.node(candidate2), NodeWithMapper.node(candidate3))
        );

        assertThatThrownBy(draw::init)
            .isExactlyInstanceOf(NoneOfConditionalNodeMatches.class)
            .hasMessage("""
                None of conditional candidates was created:
                - node [#1] class java.lang.String (1 dependencies):
                    condition failed
                - node [#2] class java.lang.String (1 dependencies):
                    condition failed
                - node [#3] class java.lang.String (1 dependencies):
                    condition failed
                """);
    }

    @Test
    void andConditionMatchesWhenEveryConditionMatched() {
        var condition = GraphCondition.and(
            new NodeConditionImpl(GraphCondition.ConditionResult.matched("first matched")),
            new NodeConditionImpl(GraphCondition.ConditionResult.matched("second matched"))
        );

        assertThat(condition.eval()).isInstanceOf(GraphCondition.ConditionResult.Matched.class);
    }

    @Test
    void andConditionFailsWhenSomeConditionFailed() {
        var condition = GraphCondition.and(
            new NodeConditionImpl(GraphCondition.ConditionResult.matched("first matched")),
            new NodeConditionImpl(GraphCondition.ConditionResult.failed("second failed"))
        );

        var result = condition.eval();

        assertThat(result).isInstanceOf(GraphCondition.ConditionResult.Failed.class);
        assertThat(((GraphCondition.ConditionResult.Failed) result).reason()).contains("second failed");
    }

    @Test
    void componentWithOwnAndInheritedConditionIsCreatedWhenBothMatched() throws Exception {
        var draw = new ApplicationGraphDraw(GraphTest.class);
        var ownCondition = draw.addNode(GraphCondition.class, null, null, List.of(), List.of(), List.of(), g -> new NodeConditionImpl(GraphCondition.ConditionResult.matched("own matched")));
        var parentCondition = draw.addNode(GraphCondition.class, null, null, List.of(), List.of(), List.of(), g -> new NodeConditionImpl(GraphCondition.ConditionResult.matched("parent matched")));
        var inner = draw.addNode(
            String.class,
            null,
            g -> GraphCondition.and(g.condition(parentCondition), g.condition(ownCondition)).eval(),
            List.of(ownCondition, parentCondition),
            List.of(ownCondition, parentCondition),
            List.of(),
            g -> "inner"
        );
        var outer = draw.addNode(String.class, null, g -> g.condition(parentCondition).eval(), List.of(inner), List.of(inner), List.of(), g -> g.get(inner) + "-outer");

        var graph = draw.init();

        assertThat(graph.get(outer)).isEqualTo("inner-outer");
        graph.release();
    }


    private static Node<GraphCondition> addFirstVersionCondition(ApplicationGraphDraw draw, Node<Integer> configNode) {
        return draw.addNode(GraphCondition.class, null, null, List.of(configNode), List.of(configNode), List.of(), g -> {
            var version = g.get(configNode);
            return () -> version == 1 ? GraphCondition.ConditionResult.matched("on") : GraphCondition.ConditionResult.failed("off");
        });
    }

    private record Pool(AtomicInteger closeCount, CountDownLatch closedLatch) implements AutoCloseable {
        private int closed() {
            return this.closeCount.get();
        }

        @Override
        public void close() {
            this.closeCount.incrementAndGet();
            this.closedLatch.countDown();
        }
    }

    /**
     * <pre>
     * {@code
     *   config ___________ pool ______ server
     *     |                 |
     * condition ---------- alias ----- feature
     * }
     * </pre>
     * The condition of the alias and the feature fails on the first refresh. The users of the pool check on release that it stays open until they finish.
     * The feature takes longer than the server, so the pool has to wait for the users of the alias too.
     */
    private static class SharedPoolGraph {
        private final List<Pool> pools = new CopyOnWriteArrayList<>();
        private final List<String> releasedUsers = new CopyOnWriteArrayList<>();
        private final ApplicationGraphDraw draw = new ApplicationGraphDraw(GraphTest.class);
        private final AtomicInteger version = new AtomicInteger(0);
        private final Node<Integer> config = draw.addNode(Integer.class, null, null, List.of(), List.of(), List.of(), _ -> version.incrementAndGet());
        private final Node<GraphCondition> condition = addFirstVersionCondition(draw, config);
        private final InitializedGraph graph;

        private SharedPoolGraph(boolean conditionalPool, boolean wrappedPool) {
            var pool = this.<Object>addNode(conditionalPool, config, _ -> {
                var value = new Pool(new AtomicInteger(0), new CountDownLatch(1));
                this.pools.add(value);
                return wrappedPool ? new LifecycleWrapper<>(value, _ -> {}, Pool::close) : value;
            });
            var alias = this.addNode(true, pool, g -> unwrap(g.get(pool)));
            this.addNode(conditionalPool, pool, g -> this.user("server", unwrap(g.get(pool)), 50));
            this.addNode(true, alias, g -> this.user("feature", g.get(alias), 200));
            this.graph = this.draw.init();
        }

        private <T> Node<T> addNode(boolean conditional, Node<?> dependency, Graph.Factory<T> factory) {
            return conditional
                ? this.draw.addNode(Object.class, null, g -> g.condition(this.condition).eval(),
                    List.of(this.condition, dependency), List.of(this.condition, dependency), List.of(), factory)
                : this.draw.addNode(Object.class, null, null, List.of(dependency), List.of(dependency), List.of(), factory);
        }

        private static Pool unwrap(Object pool) {
            return (Pool) (pool instanceof Wrapped<?> wrapped ? wrapped.value() : pool);
        }

        private AutoCloseable user(String name, Pool pool, int releaseMillis) {
            return () -> this.releasedUsers.add(name + ", pool closed: " + pool.closedLatch().await(releaseMillis, TimeUnit.MILLISECONDS));
        }

        private void refresh() {
            this.graph.refresh(this.config);
        }
    }


    /**
     * <pre>
     * {@code
     *                ________ root _________
     *               |                      |
     *           _object1_              _object2_   <------ interceptor1
     *          /         \            /         \
     *     [direct]    [direct]   [valueOf]    [direct]
     *       /              \       /              \
     * _object3_          _object4_            _object5_
     * }
     * </pre>
     */
    private static class ReferenceGraph {
        private final AtomicLong absoluteTime = new AtomicLong();
        private final ApplicationGraphDraw draw = new ApplicationGraphDraw(ReferenceGraph.class);
        private final TestObjectFactory rootFactory = factory("root", absoluteTime, Set.of());
        private final Node<TestObject> rootNode = draw.addNode(TestObject.class, TAG, null, List.of(), List.of(), List.of(), rootFactory);
        private final TestObjectFactory object1Factory = factory("o1", absoluteTime, Set.of(), rootNode);
        private final Node<TestObject> object1Node = draw.addNode(TestObject.class, TAG, null, List.of(rootNode), List.of(rootNode), List.of(), object1Factory);
        private final TestObjectFactory interceptor1Factory = factory("i1", absoluteTime, Set.of());
        private final Node<TestObject> interceptor1 = draw.addNode(TestObject.class, TAG, null, List.of(), List.of(), List.of(), interceptor1Factory);
        private final TestObjectFactory object2Factory = factory("o2", absoluteTime, Set.of(), rootNode);
        private final Node<TestObject> object2Node = draw.addNode(TestObject.class, TAG, null, List.of(rootNode), List.of(rootNode), List.of(interceptor1), object2Factory);
        private final TestObjectFactory object3Factory = factory("o3", absoluteTime, Set.of(), object1Node);
        private final Node<TestObject> object3Node = draw.addNode(TestObject.class, TAG, null, List.of(object1Node), List.of(object1Node), List.of(), object3Factory);
        private final TestObjectFactory object4Factory = factory("o4", absoluteTime, Set.of(object2Node), object1Node);
        private final Node<TestObject> object4Node = draw.addNode(TestObject.class, TAG, null, List.of(object1Node, object2Node), List.of(object1Node), List.of(), object4Factory);
        private final TestObjectFactory object5Factory = factory("o5", absoluteTime, Set.of(), object2Node);
        private final Node<TestObject> object5Node = draw.addNode(TestObject.class, TAG, null, List.of(object2Node), List.of(object2Node), List.of(), object5Factory);

        private final InitializedGraph graph = this.draw.init();

        public static ReferenceGraph graph() {
            return new ReferenceGraph();
        }

        public void refresh(Node<?> node) {
            this.graph.refresh(node);
        }

        public void release() {
            try {
                this.graph.release();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        public TestObject root() {
            return this.graph.get(rootNode);
        }

        public Node<TestObject> rootNode() {
            return this.rootNode;
        }

        public TestObjectFactory rootFactory() {
            return this.rootFactory;
        }

        public TestObject object1() {
            return this.graph.get(object1Node);
        }

        public TestObjectFactory factory1() {
            return this.object1Factory;
        }

        public Node<TestObject> node1() {
            return this.object1Node;
        }

        public TestObject object2() {
            return this.graph.get(object2Node);
        }

        public TestObjectFactory factory2() {
            return this.object2Factory;
        }

        public Node<TestObject> node2() {
            return this.object2Node;
        }

        public TestObject object3() {
            return this.graph.get(object3Node);
        }

        public TestObjectFactory factory3() {
            return this.object3Factory;
        }

        public Node<TestObject> node3() {
            return this.object3Node;
        }

        public TestObject object4() {
            return this.graph.get(object4Node);
        }

        public TestObjectFactory factory4() {
            return this.object4Factory;
        }


        public Node<TestObject> node4() {
            return this.object4Node;
        }

        public TestObject object5() {
            return this.graph.get(object5Node);
        }

        public TestObjectFactory factory5() {
            return this.object5Factory;
        }


        public Node<TestObject> node5() {
            return this.object5Node;
        }

        public TestObjectFactory interceptor1Factory() {
            return this.interceptor1Factory;
        }

        public Node<TestObject> interceptor1Node() {
            return this.interceptor1;
        }

        public TestObject interceptor1() {
            return this.graph.get(this.interceptor1);
        }
    }


    private static class TestObject implements Lifecycle, GraphInterceptor<TestObject>, RefreshListener {
        private final TestObjectFactory.Type type;
        private final List<Object> dependencies;
        private final AtomicLong absoluteTime;
        private final String name;

        private volatile long initTime = -1;
        private volatile long releaseTime = -1;
        private volatile long interceptInitTime = -1;
        private volatile long interceptReleaseTime = -1;
        private volatile long refreshTime = -1;

        private TestObject(String name, AtomicLong absoluteTime, TestObjectFactory.Type type, List<Object> dependencies) {
            this.absoluteTime = absoluteTime;
            this.name = name;
            this.type = type;
            this.dependencies = dependencies;
        }

        @Override
        public void init() {
            this.initTime = absoluteTime.getAndIncrement();
            for (var dependency : dependencies) {
                if (dependency instanceof ValueOf<?> valueOf) {
                    assert valueOf.get() != null;
                }
            }
            if (this.type == TestObjectFactory.Type.INIT_ERROR) {
                throw new RuntimeException("mock");
            }
        }

        @Override
        public void release() {
            var releaseTime = absoluteTime.getAndIncrement();
            for (var dependency : dependencies) {
                if (dependency instanceof ValueOf<?> valueOf) {
                    assert valueOf.get() != null;
                    assertThat(valueOf.get())
                        .isInstanceOf(TestObject.class)
                        .asInstanceOf(InstanceOfAssertFactories.type(TestObject.class))
                        .withFailMessage("Dependency of <" + name + ">  (" + ((TestObject) valueOf.get()).name + ") is not released")
                        .satisfies(o -> Assertions.assertThat(o.releaseTime).isEqualTo(-1))
                        .satisfies(o -> Assertions.assertThat(o.interceptReleaseTime).isEqualTo(-1));
                } else {
                    assertThat(dependency)
                        .asInstanceOf(InstanceOfAssertFactories.type(TestObject.class))
                        .withFailMessage("Dependency of <" + name + ">  (" + ((TestObject) dependency).name + ") is not released")
                        .satisfies(o -> Assertions.assertThat(o.releaseTime).isEqualTo(-1))
                        .satisfies(o -> Assertions.assertThat(o.interceptReleaseTime).isEqualTo(-1));
                }
            }

            this.releaseTime = releaseTime;
            if (this.type == TestObjectFactory.Type.RELEASE_ERROR) {
                throw new RuntimeException();
            }
        }


        @Override
        public TestObject afterInit(TestObject value) {
            assertThat(initTime).isGreaterThan(-1);
            value.interceptInitTime = absoluteTime.getAndIncrement();
            if (this.type == TestObjectFactory.Type.INTERCEPT_INIT_ERROR) {
                throw new RuntimeException();
            }
            return value;
        }

        @Override
        public TestObject beforeRelease(TestObject value) {
            assertThat(releaseTime).isEqualTo(-1L);
            value.interceptReleaseTime = absoluteTime.getAndIncrement();
            if (this.type == TestObjectFactory.Type.INTERCEPT_RELEASE_ERROR) {
                throw new RuntimeException();
            }
            assertThat(releaseTime).isEqualTo(-1L);
            return value;
        }

        @Override
        public void graphRefreshed() {
            this.refreshTime = absoluteTime.getAndIncrement();
        }

        public TestObject verifyInitialized() {
            assertThat(this.initTime).isGreaterThan(-1);
            return this;
        }

        public TestObject verifyReleased() {
            assertThat(this.releaseTime).isGreaterThan(-1);
            return this;
        }

        public TestObject verifyNotReleased() {
            assertThat(this.releaseTime).isEqualTo(-1);
            return this;
        }

        public TestObject verifyInitializedAfter(TestObject other) {
            assertThat(this.initTime).isGreaterThan(other.initTime);
            return this;
        }

        public TestObject verifyReleasedAfter(TestObject other) {
            assertThat(this.releaseTime).isGreaterThan(other.releaseTime);
            return this;
        }

        public void verifyInitIntercepted() {
            assertThat(this.interceptInitTime).isGreaterThan(-1);
        }

        public void verifyReleaseIntercepted() {
            assertThat(this.interceptReleaseTime).isGreaterThan(-1);
        }

        public void verifyReleaseNotIntercepted() {
            assertThat(this.interceptReleaseTime).isLessThan(-1);
        }

    }

    private static class TestObjectFactory implements Graph.Factory<TestObject> {
        private final AtomicInteger counter = new AtomicInteger(0);
        private final AtomicReference<Type> type = new AtomicReference<>(Type.SIMPLE);
        private final ConcurrentLinkedDeque<TestObject> objects = new ConcurrentLinkedDeque<>();
        private final Set<Node<TestObject>> nonRefreshDependencies;
        private final List<Node<TestObject>> dependencies;
        private final AtomicLong absoluteTime;
        private final String name;

        @SafeVarargs
        private TestObjectFactory(String name, AtomicLong absoluteTime, Set<Node<TestObject>> nonRefreshDependencies, Node<TestObject>... createDependencies) {
            this.name = name;
            this.absoluteTime = absoluteTime;
            this.nonRefreshDependencies = nonRefreshDependencies;
            this.dependencies = new ArrayList<>(createDependencies.length);
            this.dependencies.addAll(Arrays.asList(createDependencies));
        }

        private enum Type {
            SIMPLE, CREATE_ERROR, INIT_ERROR, RELEASE_ERROR, INTERCEPT_INIT_ERROR, INTERCEPT_RELEASE_ERROR, SAME_VALUE
        }

        @Override
        public TestObject get(RefreshableGraph graph) {
            if (this.type.compareAndSet(Type.SAME_VALUE, Type.SIMPLE)) {
                return this.objects.peekLast();
            }
            if (this.type.compareAndSet(Type.CREATE_ERROR, Type.SIMPLE)) {
                throw new RuntimeException("mock");
            }

            this.counter.incrementAndGet();
            var dependencies = this.dependencies.stream()
                .map(dep -> {
                    if (nonRefreshDependencies.contains(dep)) {
                        return graph.valueOf(dep);
                    } else {
                        return graph.get(dep);
                    }
                })
                .toList();
            var object = new TestObject(name, absoluteTime, this.type.get(), dependencies);
            this.objects.offer(object);
            return object;
        }

        public void verifyCount(int count) {
            assertThat(counter.get()).isEqualTo(count);
        }

        public void nextIsSame() {
            this.type.set(Type.SAME_VALUE);
        }

        public void nextIsCreateError() {
            this.type.set(Type.CREATE_ERROR);
        }

        public void nextIsInitError() {
            this.type.set(Type.INIT_ERROR);
        }

        public void nextIsInterceptInitError() {
            this.type.set(Type.INTERCEPT_INIT_ERROR);
        }

        public void nextIsReleaseError() {
            this.type.set(Type.RELEASE_ERROR);
        }

        public void nextIsInterceptReleaseError() {
            this.type.set(Type.INTERCEPT_RELEASE_ERROR);
        }

        public TestObject lastCreated() {
            return this.objects.peekLast();
        }
    }

    @SafeVarargs
    private static TestObjectFactory factory(String name, AtomicLong absoluteTime, Set<Node<TestObject>> nonRefreshDependencies, Node<TestObject>... dependencies) {
        return new TestObjectFactory(name, absoluteTime, nonRefreshDependencies, dependencies);
    }
}
