package io.koraframework.kora.app.annotation.processor;

import io.koraframework.application.graph.GraphCondition;
import io.koraframework.application.graph.Lifecycle;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;

public class ConditionalComponentTest extends AbstractKoraAppTest {
    public static class MatchesCondition implements GraphCondition {
        @Override
        public ConditionResult eval() {
            return new ConditionResult.Matched("test");
        }
    }

    public static class FailedCondition implements GraphCondition {
        @Override
        public ConditionResult eval() {
            return new ConditionResult.Failed("test");
        }
    }

    public static volatile boolean FLAG = false;

    public static class FlagCondition implements GraphCondition {
        @Override
        public ConditionResult eval() {
            return FLAG ? new ConditionResult.Matched("flag") : new ConditionResult.Failed("flag");
        }
    }

    public static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    public static class TestLifecycle implements Lifecycle {
        public TestLifecycle() { EVENTS.add("create"); }

        @Override
        public void init() { EVENTS.add("init"); }

        @Override
        public void release() { EVENTS.add("release"); }
    }

    @Test
    public void testConditionalOnClass() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(TestInterface object) { return java.util.Objects.requireNonNull(object); }
            
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
                default GraphCondition matches() { return new  io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition(); }
            
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new  io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }
            }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
            public class TestClass1 implements TestInterface{
            }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
            public class TestClass2 implements TestInterface{
            }
            """, """
            public interface TestInterface {}
            """);
        assertThat(draw.getNodes()).hasSize(5);
        var graph = draw.init();
        var class1Node = draw.getNodes()
            .stream()
            .filter(n -> n.type().toString().contains("TestClass1"))
            .findFirst()
            .get();
        var class2Node = draw.getNodes()
            .stream()
            .filter(n -> n.type().toString().contains("TestClass2"))
            .findFirst()
            .get();
        Assertions.assertThat(graph.get(class1Node)).isNotNull();
        Assertions.assertThatThrownBy(() -> graph.get(class2Node))
            .hasMessage("Graph node value was not initialized because condition failed: test");
    }

    @Test
    public void testNullableDependencyOnConditionalComponent() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default String root(@Nullable TestClass1 matched, @Nullable TestClass2 failed) {
                    return (matched == null ? "null" : "matched") + "," + (failed == null ? "null" : "failed");
                }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
                default GraphCondition matches() { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition(); }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }
            }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
            public class TestClass1 {}
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
            public class TestClass2 {}
            """);
        var graph = draw.init();
        var rootNode = draw.getNodes()
            .stream()
            .filter(n -> n.type().equals(String.class))
            .findFirst()
            .get();
        Assertions.assertThat(graph.get(rootNode)).isEqualTo("matched,null");
    }

    @Test
    public void testConditionFailedOnRoot() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default Object root(TestInterface object) { return java.util.Objects.requireNonNull(object); }
            
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new  io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }
            }
            """, """
            @Component
            public class TestClass1 implements TestInterface{
            }
            """, """
            public interface TestInterface {}
            """);
        assertThat(draw.getNodes()).hasSize(3);
        var graph = draw.init();
        var conditionNode = draw.getNodes()
            .stream()
            .filter(n -> n.type().equals(GraphCondition.class))
            .findFirst()
            .get();
        for (var node : draw.getNodes()) {
            if (node == conditionNode) {
                Assertions.assertThat(graph.get(node)).isNotNull();
            } else {
                Assertions.assertThatThrownBy(() -> graph.get(node))
                    .hasMessage("Graph node value was not initialized because condition failed: test");
            }
        }
    }

    @Test
    public void testConditionFailedOnRootWithIntermediateNode() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default Object root(TestClass1 object) { return java.util.Objects.requireNonNull(object); }
            
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new  io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }
            }
            """, """
            @Component
            public class TestClass1 {  public TestClass1(TestClass2 val){}  }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
            public class TestClass2 {}
            """);
        assertThat(draw.getNodes()).hasSize(4);
        var graph = draw.init();
        var conditionNode = draw.getNodes()
            .stream()
            .filter(n -> n.type().equals(GraphCondition.class))
            .findFirst()
            .get();
        for (var node : draw.getNodes()) {
            if (node == conditionNode) {
                Assertions.assertThat(graph.get(node)).isNotNull();
            } else {
                Assertions.assertThatThrownBy(() -> graph.get(node));
            }
        }
    }

    @Test
    public void testMultipleRootConditions() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default Integer root1(TestClass1 object) { return 42; }
            
                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
                default String root2(TestClass1 object) { return java.util.Objects.requireNonNull(object).toString(); }
            
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
                default GraphCondition matches() { return new  io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition(); }
            
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new  io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }
            }
            """, """
            @Component
            public class TestClass1 {  public TestClass1(TestClass2 val){}  }
            """, """
            @Component
            public class TestClass2 {}
            """);
        assertThat(draw.getNodes()).hasSize(6);
        var graph = draw.init();
        for (var node : draw.getNodes()) {
            if (node.type().equals(Integer.class)) {
                Assertions.assertThatThrownBy(() -> graph.get(node));
            } else {
                Assertions.assertThat(graph.get(node)).isNotNull();
            }
        }
    }

    @Test
    public void testConditionalWithAll() {
        var draw = compile("""
            import io.koraframework.application.graph.All;import io.koraframework.application.graph.PromiseOf;import io.koraframework.application.graph.ValueOf;@KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(All<TestInterface> o1, All<PromiseOf<TestInterface>> o2, All<ValueOf<TestInterface>> o3) {
                    o1.forEach(java.util.Objects::requireNonNull);
                    o2.forEach(java.util.Objects::requireNonNull);
                    o3.forEach(java.util.Objects::requireNonNull);
                    return o2.iterator().next();
                }
            
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
                default GraphCondition matches() { return new  io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition(); }
            
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new  io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }
            }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
            public class TestClass1 implements TestInterface{
            }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
            public class TestClass2 implements TestInterface{
            }
            """, """
            public interface TestInterface {}
            """);
        assertThat(draw.getNodes()).hasSize(5);
        var graph = draw.init();
        var class1Node = draw.getNodes()
            .stream()
            .filter(n -> n.type().toString().contains("TestClass1"))
            .findFirst()
            .get();
        var class2Node = draw.getNodes()
            .stream()
            .filter(n -> n.type().toString().contains("TestClass2"))
            .findFirst()
            .get();
        Assertions.assertThat(graph.get(class1Node)).isNotNull();
        Assertions.assertThatThrownBy(() -> graph.get(class2Node))
            .hasMessage("Graph node value was not initialized because condition failed: test");
    }

    @Test
    public void testConditionsWithDependencies() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(TestClass1 o1, TestClass2 o2) { return o1; }

                default Dep1 dep1() { return new Dep1(); }

                default Dep2 dep2() { return new Dep2(); }

                @Tag(Cond1.class)
                default GraphCondition cond1(Dep1 dep) { return new Cond1(); }

                @Tag(Cond2.class)
                default GraphCondition cond2(Dep2 dep) { return new Cond2(); }
            }
            """, """
            public class Dep1 {}
            """, """
            public class Dep2 {}
            """, """
            public class Cond1 implements GraphCondition {
                @Override
                public ConditionResult eval() { return new ConditionResult.Matched("cond1"); }
            }
            """, """
            public class Cond2 implements GraphCondition {
                @Override
                public ConditionResult eval() { return new ConditionResult.Matched("cond2"); }
            }
            """, """
            @Component
            @Conditional(tag = Cond1.class)
            public class TestClass1 {}
            """, """
            @Component
            @Conditional(tag = Cond2.class)
            public class TestClass2 {}
            """);

        var graph = draw.init();
        var class1Node = draw.getNodes().stream().filter(n -> n.type().toString().contains("TestClass1")).findFirst().get();
        var class2Node = draw.getNodes().stream().filter(n -> n.type().toString().contains("TestClass2")).findFirst().get();
        Assertions.assertThat(graph.get(class1Node)).isNotNull();
        Assertions.assertThat(graph.get(class2Node)).isNotNull();
    }

    @Test
    public void testConditionWithSeveralDependencies() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(TestClass1 o) { return o; }

                default Dep1 dep1() { return new Dep1(); }

                default Dep2 dep2(Dep1 dep) { return new Dep2(); }

                default Dep3 dep3(Dep2 dep) { return new Dep3(); }

                @Tag(Cond1.class)
                default GraphCondition cond1(Dep1 first, Dep3 last) { return new Cond1(); }
            }
            """, """
            public class Dep1 {}
            """, """
            public class Dep2 {}
            """, """
            public class Dep3 {}
            """, """
            public class Cond1 implements GraphCondition {
                @Override
                public ConditionResult eval() { return new ConditionResult.Matched("cond1"); }
            }
            """, """
            @Component
            @Conditional(tag = Cond1.class)
            public class TestClass1 {}
            """);

        var graph = draw.init();
        var class1Node = draw.getNodes().stream().filter(n -> n.type().toString().contains("TestClass1")).findFirst().get();
        Assertions.assertThat(graph.get(class1Node)).isNotNull();
    }

    @Test
    public void testCycleThroughAllIsReportedAsCircularDependency() {
        Assertions.assertThatThrownBy(() -> compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(TestInterface o) { return o; }

                @Tag(Cond1.class)
                default GraphCondition cond1(All<TestInterface> all) { return new Cond1(); }
            }
            """, """
            public interface TestInterface {}
            """, """
            public class Cond1 implements GraphCondition {
                @Override
                public ConditionResult eval() { return new ConditionResult.Matched("cond1"); }
            }
            """, """
            @Component
            @Conditional(tag = Cond1.class)
            public class TestClass1 implements TestInterface {}
            """))
            .hasMessageContaining("Circular dependency found:");
    }

    @Test
    public void testRefreshWithNullableDependencyOnFailedConditional() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }

                default Integer config() { return 1; }

                @Root
                default String root(Integer config, @Nullable TestClass1 c) { return config + "," + c; }
            }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
            public class TestClass1 {}
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();
        var rootNode = draw.getNodes().stream().filter(n -> n.type().equals(String.class)).findFirst().get();

        graph.refresh(configNode);

        Assertions.assertThat(graph.get(rootNode)).isEqualTo("1,null");
    }

    @Test
    public void testRefreshKeepsConsumerOfStillFailedConditional() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }

                default Integer config() { return 1; }

                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default Long feature(Integer config) { return 2L; }

                @Root
                default StringBuilder root(@Nullable Long feature) { return new StringBuilder(); }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();
        var rootNode = draw.getNodes().stream().filter(n -> n.type().equals(StringBuilder.class)).findFirst().get();
        var root = graph.get(rootNode);

        graph.refresh(configNode);

        Assertions.assertThat(graph.get(rootNode)).isSameAs(root);
    }

    @Test
    public void testRefreshWithFailedConditionalRootThatHasDependencies() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }

                default Integer config() { return 1; }

                default Long other(Integer config) { return 2L; }

                class Job {}

                default Job job(Integer config) { return new Job(); }

                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default String disabledFeature(Job job) { return "x"; }

                @Root
                default StringBuilder app(Long other) { return new StringBuilder(); }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();
        var disabledNode = draw.getNodes().stream().filter(n -> n.type().equals(String.class)).findFirst().get();

        graph.refresh(configNode);

        Assertions.assertThatThrownBy(() -> graph.get(disabledNode))
            .hasMessage("Graph node value was not initialized because condition failed: test");
    }

    @Test
    public void testRefreshWithOneOfConditionalDependency() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
                default GraphCondition matches() { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition(); }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default GraphCondition failed() { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition(); }

                default Integer config() { return 1; }

                interface Store {}

                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition.class)
                default Store redis() { return new Store() {}; }

                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
                default Store memory() { return new Store() {}; }

                @Root
                default String root(Integer config, Store store) { return "x"; }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();
        var rootNode = draw.getNodes().stream().filter(n -> n.type().equals(String.class)).findFirst().get();

        graph.refresh(configNode);

        Assertions.assertThat(graph.get(rootNode)).isEqualTo("x");
    }

    @Test
    public void testComponentReleasedWhenConditionFailsOnRefresh() throws Exception {
        EVENTS.clear();
        FLAG = true;
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                default Integer config() { return io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FLAG ? 1 : 0; }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default GraphCondition flag(Integer config) { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition(); }

                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle job() {
                    return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle();
                }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();
        Assertions.assertThat(EVENTS).containsExactly("create", "init");

        FLAG = false;
        graph.refresh(configNode);
        Assertions.assertThat(EVENTS).containsExactly("create", "init", "release");

        graph.release();
        Assertions.assertThat(EVENTS).containsExactly("create", "init", "release");
    }

    @Test
    public void testSharedComponentIsNotReleasedWhenConditionOfItsAliasFails() throws Exception {
        EVENTS.clear();
        FLAG = true;
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                default Integer config() { return io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FLAG ? 1 : 0; }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default GraphCondition flag(Integer config) { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition(); }

                default io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle shared() {
                    return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle();
                }

                @Tag(String.class)
                default io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle alias(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle shared) {
                    return shared;
                }

                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default String feature(@Tag(String.class) io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle alias) { return "feature"; }

                @Root
                default StringBuilder consumer(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle shared) { return new StringBuilder(); }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();

        FLAG = false;
        graph.refresh(configNode);
        Assertions.assertThat(EVENTS).containsExactly("create", "init", "init");

        graph.release();
        Assertions.assertThat(EVENTS).containsExactly("create", "init", "init", "release");
    }

    @Test
    public void testWrappedValueIsNotReleasedWhenConditionOfComponentReturningItFails() throws Exception {
        EVENTS.clear();
        FLAG = true;
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                default Integer config() { return io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FLAG ? 1 : 0; }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default GraphCondition flag(Integer config) { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition(); }

                default Wrapped<io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle> wrapper() {
                    var value = new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle();
                    return () -> value;
                }

                @Root
                default StringBuilder consumer(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle value) { return new StringBuilder(); }

                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                @Tag(String.class)
                default io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle alias(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle value) {
                    return value;
                }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();

        FLAG = false;
        graph.refresh(configNode);

        Assertions.assertThat(EVENTS).containsExactly("create", "init");
    }

    @Test
    public void testObjectOfComponentsWithOppositeConditionsIsReleasedOnce() throws Exception {
        EVENTS.clear();
        FLAG = true;
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                default Integer config() { return io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FLAG ? 1 : 0; }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default GraphCondition flag(Integer config) { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition(); }

                io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle SHARED = new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle();

                @Tag(String.class)
                default GraphCondition notFlag(Integer config) {
                    return () -> config == 1 ? new GraphCondition.ConditionResult.Failed("flag") : new GraphCondition.ConditionResult.Matched("flag");
                }

                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle first() { return SHARED; }

                @Root
                @Tag(String.class)
                @Conditional(tag = String.class)
                default io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle second() { return SHARED; }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();

        FLAG = false;
        graph.refresh(configNode);
        Assertions.assertThat(EVENTS).containsExactly("create", "init", "init");

        graph.release();
        Assertions.assertThat(EVENTS).containsExactly("create", "init", "init", "release");
    }

    @Test
    public void testFailedRefreshKeepsComponentWhoseConditionFails() throws Exception {
        EVENTS.clear();
        FLAG = true;
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                default Integer config() { return io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FLAG ? 1 : 0; }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default GraphCondition flag(Integer config) { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition(); }

                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle job() {
                    return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle();
                }

                @Root
                default String broken(Integer config) {
                    if (config == 0) throw new IllegalStateException("broken");
                    return "ok";
                }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();
        var jobNode = draw.getNodes().stream().filter(n -> n.type().equals(TestLifecycle.class)).findFirst().get();
        var job = graph.get(jobNode);

        FLAG = false;
        Assertions.assertThatThrownBy(() -> graph.refresh(configNode)).hasMessage("broken");
        Assertions.assertThat(graph.get(jobNode)).isSameAs(job);
        Assertions.assertThat(EVENTS).containsExactly("create", "init");

        graph.release();
        Assertions.assertThat(EVENTS).containsExactly("create", "init", "release");
    }

    @Test
    public void testComponentWhoseConditionFailsIsReleasedBeforeItsDependency() throws Exception {
        EVENTS.clear();
        FLAG = true;
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                default Integer config() { return io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FLAG ? 1 : 0; }

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default GraphCondition flag(Integer config) { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition(); }

                class Pool extends io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle {
                    public void release() { io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.EVENTS.add("release pool"); }
                }

                default Pool pool(Integer config) { return new Pool(); }

                @Root
                @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FlagCondition.class)
                default io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle job(ValueOf<Pool> pool) {
                    return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.TestLifecycle();
                }

                @Root
                default StringBuilder consumer(Pool pool) { return new StringBuilder(); }
            }
            """);
        var graph = draw.init();
        var configNode = draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().get();
        EVENTS.clear();

        FLAG = false;
        graph.refresh(configNode);

        Assertions.assertThat(EVENTS).containsExactly("create", "init", "release", "release pool");
    }
}
