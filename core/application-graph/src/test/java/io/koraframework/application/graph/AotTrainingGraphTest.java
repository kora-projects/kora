package io.koraframework.application.graph;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * With -Dkora.aot.training=true a failed component does not stop the initialization of the other ones.
 */
class AotTrainingGraphTest {
    private static final Class<?> TAG = null;

    static {
        if (LoggerFactory.getLogger(AotTrainingGraphTest.class) instanceof Logger log) {
            log.setLevel(Level.OFF);
        }
    }

    @BeforeEach
    void enableTraining() {
        System.setProperty("kora.aot.training", "true");
    }

    @AfterEach
    void disableTraining() {
        System.clearProperty("kora.aot.training");
    }

    static final class Component implements Lifecycle {
        private final AtomicInteger inits;
        private final AtomicInteger releases;
        private final boolean failInit;

        Component(AtomicInteger inits, AtomicInteger releases, boolean failInit) {
            this.inits = inits;
            this.releases = releases;
            this.failInit = failInit;
        }

        @Override
        public void init() {
            this.inits.incrementAndGet();
            if (this.failInit) {
                throw new IllegalStateException("connection refused");
            }
        }

        @Override
        public void release() {
            this.releases.incrementAndGet();
        }
    }

    @Test
    void failedInitKeepsNodeAndInitializesDependents() throws Exception {
        var draw = new ApplicationGraphDraw(AotTrainingGraphTest.class);
        var inits = new AtomicInteger();
        var releases = new AtomicInteger();
        Node<Component> failing = draw.addNode(Component.class, TAG, null, List.of(), List.of(), List.of(), g -> new Component(inits, releases, true));
        Node<Component> dependent = draw.addNode(Component.class, TAG, null, List.of(failing), List.of(failing), List.of(), g -> {
            g.get(failing);
            return new Component(inits, releases, false);
        });
        Node<Component> unrelated = draw.addNode(Component.class, TAG, null, List.of(), List.of(), List.of(), g -> new Component(inits, releases, false));

        var graph = draw.init();

        assertThat(graph.get(failing)).isNotNull();
        assertThat(graph.get(dependent)).isNotNull();
        assertThat(graph.get(unrelated)).isNotNull();
        assertThat(inits).hasValue(3);

        graph.release();

        assertThat(releases).hasValue(3);
    }

    @Test
    void failedFactorySkipsOnlyItsDependents() {
        var draw = new ApplicationGraphDraw(AotTrainingGraphTest.class);
        var created = new AtomicInteger();
        Node<Object> failing = draw.addNode(Object.class, TAG, null, List.of(), List.of(), List.of(), g -> {
            throw new IllegalStateException("factory failed");
        });
        Node<Object> dependent = draw.addNode(Object.class, TAG, null, List.of(failing), List.of(failing), List.of(), g -> {
            created.incrementAndGet();
            return g.get(failing);
        });
        Node<Object> slow = draw.addNode(Object.class, TAG, null, List.of(), List.of(), List.of(), g -> {
            Thread.sleep(200);
            return new Object();
        });
        Node<Object> afterSlow = draw.addNode(Object.class, TAG, null, List.of(slow), List.of(slow), List.of(), g -> {
            created.incrementAndGet();
            return new Object();
        });

        var graph = draw.init();

        assertThat(created).hasValue(1);
        assertThat(graph.get(afterSlow)).isNotNull();
        assertThatThrownBy(() -> graph.get(failing)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> graph.get(dependent)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failedInterceptorKeepsNotInterceptedObject() {
        var draw = new ApplicationGraphDraw(AotTrainingGraphTest.class);
        var afterInterceptor = new AtomicInteger();
        Node<GraphInterceptor<String>> failing = draw.addNode(GraphInterceptor.class, TAG, null, List.of(), List.of(), List.of(), g -> new GraphInterceptor<String>() {
            @Override
            public String afterInit(String value) {
                throw new IllegalStateException("migration failed");
            }

            @Override
            public String beforeRelease(String value) {
                return value;
            }
        });
        Node<GraphInterceptor<String>> next = draw.addNode(GraphInterceptor.class, TAG, null, List.of(), List.of(), List.of(), g -> new GraphInterceptor<String>() {
            @Override
            public String afterInit(String value) {
                afterInterceptor.incrementAndGet();
                return value + "-intercepted";
            }

            @Override
            public String beforeRelease(String value) {
                return value;
            }
        });
        Node<String> value = draw.addNode(String.class, TAG, null, List.of(), List.of(), List.of(failing, next), g -> "value");

        var graph = draw.init();

        assertThat(graph.get(value)).isEqualTo("value-intercepted");
        assertThat(afterInterceptor).hasValue(1);
    }

    @Test
    void notCreatedInterceptorIsSkipped() throws Exception {
        var draw = new ApplicationGraphDraw(AotTrainingGraphTest.class);
        Node<GraphInterceptor<String>> failing = draw.addNode(GraphInterceptor.class, TAG, null, List.of(), List.of(), List.of(), g -> {
            throw new IllegalStateException("interceptor failed");
        });
        Node<String> value = draw.addNode(String.class, TAG, null, List.of(), List.of(), List.of(failing), g -> "value");

        var graph = draw.init();

        assertThat(graph.get(value)).isEqualTo("value");
        graph.release();
    }

    @Test
    void refreshStillFailsOnError() {
        var draw = new ApplicationGraphDraw(AotTrainingGraphTest.class);
        var fail = new AtomicInteger();
        Node<Object> node = draw.addNode(Object.class, TAG, null, List.of(), List.of(), List.of(), g -> {
            if (fail.get() > 0) {
                throw new IllegalStateException("refresh failed");
            }
            return new Object();
        });
        var graph = draw.init();
        fail.set(1);

        assertThatThrownBy(() -> graph.refresh(node)).hasMessage("refresh failed");
    }

    static final class SlowComponent implements Lifecycle {
        @Override
        public void init() throws InterruptedException {
            Thread.sleep(5_000);
        }

        @Override
        public void release() {}
    }

    @Test
    void slowInitDoesNotHoldDependents() {
        System.setProperty("kora.aot.training.stageTimeout", "200ms");
        try {
            var draw = new ApplicationGraphDraw(AotTrainingGraphTest.class);
            Node<SlowComponent> slow = draw.addNode(SlowComponent.class, TAG, null, List.of(), List.of(), List.of(), g -> new SlowComponent());
            Node<Object> dependent = draw.addNode(Object.class, TAG, null, List.of(slow), List.of(slow), List.of(), g -> {
                g.get(slow);
                return new Object();
            });
            var started = System.nanoTime();

            var graph = draw.init();

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
            assertThat(graph.get(slow)).isNotNull();
            assertThat(graph.get(dependent)).isNotNull();
        } finally {
            System.clearProperty("kora.aot.training.stageTimeout");
        }
    }

    @Test
    void slowFactoryIsNotCreatedAndItsDependentsAreSkipped() {
        System.setProperty("kora.aot.training.stageTimeout", "200ms");
        try {
            var draw = new ApplicationGraphDraw(AotTrainingGraphTest.class);
            Node<Object> slow = draw.addNode(Object.class, TAG, null, List.of(), List.of(), List.of(), g -> {
                Thread.sleep(5_000);
                return new Object();
            });
            Node<Object> dependent = draw.addNode(Object.class, TAG, null, List.of(slow), List.of(slow), List.of(), g -> g.get(slow));
            Node<Object> unrelated = draw.addNode(Object.class, TAG, null, List.of(), List.of(), List.of(), g -> new Object());
            var started = System.nanoTime();

            var graph = draw.init();

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
            assertThat(graph.get(unrelated)).isNotNull();
            assertThatThrownBy(() -> graph.get(slow)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> graph.get(dependent)).isInstanceOf(IllegalStateException.class);
        } finally {
            System.clearProperty("kora.aot.training.stageTimeout");
        }
    }

    @Test
    void withoutTrainingFailureStopsInit() {
        System.clearProperty("kora.aot.training");
        var draw = new ApplicationGraphDraw(AotTrainingGraphTest.class);
        var inits = new AtomicInteger();
        var releases = new AtomicInteger();
        draw.addNode(Component.class, TAG, null, List.of(), List.of(), List.of(), g -> new Component(inits, releases, true));

        assertThatThrownBy(draw::init).hasMessage("connection refused");
    }
}
