package io.koraframework.kora.app.annotation.processor;

import io.koraframework.application.graph.GraphCondition;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;

public class ConditionalComponentTest extends AbstractKoraAppTest {
    private static final String FAILED = "io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.FailedCondition";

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
    public void testPromisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRoot() throws Exception {
        promisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRoot("""
            @Root
            default U u(A a) { return new U(a); }
            @Root
            @Conditional(tag = FAILED.class)
            default R r(IB b) { return new R(b); }
            """);
    }

    @Test
    public void testPromisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRootDeclaredLast() throws Exception {
        promisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRoot("""
            @Root
            @Conditional(tag = FAILED.class)
            default R r(IB b) { return new R(b); }
            @Root
            default U u(A a) { return new U(a); }
            """);
    }

    private void promisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRoot(String roots) throws Exception {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Tag(FAILED.class)
                default GraphCondition failed() { return new FAILED(); }

                interface IB { String b(); }
                final class A { public final IB b; public A(IB b) { this.b = b; } }
                final class B implements IB { public B(A a) {} public String b() { return "b"; } }
                final class U { public final A a; public U(A a) { this.a = a; } }
                final class R { public R(IB b) {} }

                default A a(IB b) { return new A(b); }
                default IB b(A a) { return new B(a); }
            %s
            }
            """.formatted(roots.indent(4)).replace("FAILED", FAILED));
        var graph = draw.init();
        var u = graph.get(draw.getNodes().stream().filter(n -> n.type().getTypeName().endsWith("$U")).findFirst().get());
        var a = u.getClass().getField("a").get(u);
        var b = a.getClass().getField("b").get(a);
        var ib = java.util.Arrays.stream(b.getClass().getInterfaces()).filter(i -> i.getSimpleName().equals("IB")).findFirst().orElseThrow();
        assertThat(ib.getMethod("b").invoke(b)).isEqualTo("b");
    }

    @Test
    public void testNullableAndOptionalValueOfAndPromiseOfConditionalComponentAcrossRefresh() throws Exception {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                java.util.concurrent.atomic.AtomicInteger CONDITION_CALLS = new java.util.concurrent.atomic.AtomicInteger();

                @Tag(%s.class)
                default GraphCondition failed() {
                    return CONDITION_CALLS.getAndIncrement() %% 2 == 0 ? new %s() : new %s();
                }

                final class X {}

                @Conditional(tag = %s.class)
                default X x() { return new X(); }

                @Root
                default String root(Optional<ValueOf<X>> ov, Optional<PromiseOf<X>> op, @Nullable ValueOf<X> nv, @Nullable PromiseOf<X> np) {
                    return ov.isPresent() + "," + op.isPresent() + "," + (nv != null) + "," + (np != null);
                }
            }
            """.formatted(FAILED, FAILED, MatchesCondition.class.getCanonicalName(), FAILED));
        var graph = draw.init();
        var rootNode = draw.getNodes().stream().filter(n -> n.type().equals(String.class)).findFirst().get();
        var conditionNode = draw.getNodes().stream().filter(n -> n.type().equals(GraphCondition.class)).findFirst().orElseThrow();
        Assertions.assertThat(graph.get(rootNode)).isEqualTo("false,false,false,false");
        graph.refresh(conditionNode);
        Assertions.assertThat(graph.get(rootNode)).isEqualTo("true,true,true,true");
        graph.refresh(conditionNode);
        Assertions.assertThat(graph.get(rootNode)).isEqualTo("false,false,false,false");
    }

    @Test
    public void testRequiredAndAllDependenciesUseConditionalOverrideOrDefault() throws Exception {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                java.util.concurrent.atomic.AtomicInteger CALLS = new java.util.concurrent.atomic.AtomicInteger();

                @Tag(%1$s.class)
                default GraphCondition enabled() {
                    return CALLS.getAndIncrement() %% 2 == 0 ? new %1$s() : new %2$s();
                }

                @Root
                @DefaultComponent
                default Integer defaultNumber() { return 1; }

                @Conditional(tag = %1$s.class)
                default Integer overrideNumber() { return 2; }

                @Root
                default String root(Integer number, All<Integer> numbers) {
                    var all = new java.util.ArrayList<Integer>();
                    numbers.forEach(all::add);
                    return number + ":" + all;
                }

                @Root
                default Long zAllOnly(All<Integer> numbers) {
                    var all = new java.util.ArrayList<Integer>();
                    numbers.forEach(all::add);
                    if (all.size() != 1) {
                        throw new AssertionError("Expected one candidate: " + all);
                    }
                    return all.getFirst().longValue();
                }
            }
            """.formatted(FAILED, MatchesCondition.class.getCanonicalName()));
        var graph = draw.init();
        var condition = draw.getNodes().stream().filter(n -> n.type().equals(GraphCondition.class)).findFirst().orElseThrow();
        var allOnly = draw.getNodes().stream().filter(n -> n.type().equals(Long.class)).findFirst().orElseThrow();
        var root = draw.getNodes().stream().filter(n -> n.type().equals(String.class)).findFirst().orElseThrow();
        Assertions.assertThat(graph.get(root)).isEqualTo("1:[1]");
        Assertions.assertThat(graph.get(allOnly)).isEqualTo(1L);
        graph.refresh(condition);
        Assertions.assertThat(graph.get(root)).isEqualTo("2:[2]");
        Assertions.assertThat(graph.get(allOnly)).isEqualTo(2L);
        graph.refresh(condition);
        Assertions.assertThat(graph.get(root)).isEqualTo("1:[1]");
        Assertions.assertThat(graph.get(allOnly)).isEqualTo(1L);
    }

    @Test
    public void testCycleThroughConditionIsRejectedBeforeProxyGeneration() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> compile("""
            @KoraApp
            public interface ExampleApplication {
                interface Scheduler {}

                @Tag(%1$s.class)
                default GraphCondition enabled(Scheduler scheduler) { return new %1$s(); }

                @Root
                @Conditional(tag = %1$s.class)
                default Scheduler scheduler() { return new Scheduler() {}; }
            }
            """.formatted(FAILED)))
            .hasMessageContaining("Circular dependency through @Conditional");
    }

    @Test
    public void testExclusiveConditionalRootSwitchesAndLeavesBothStoppedOnInitFailure() throws Exception {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                java.util.concurrent.atomic.AtomicInteger CALLS = new java.util.concurrent.atomic.AtomicInteger();
                java.util.concurrent.atomic.AtomicReference<String> ACTIVE = new java.util.concurrent.atomic.AtomicReference<>();

                java.util.Set<String> LIVE = java.util.concurrent.ConcurrentHashMap.newKeySet();

                interface SwitchingRoot extends Lifecycle {}

                class Resource implements Lifecycle {
                    private final String name;
                    Resource(String name) { this.name = name; }
                    public void init() {
                        if (!LIVE.add(name)) throw new AssertionError("Resource recreated: " + name);
                    }
                    public void release() {
                        if (!LIVE.remove(name)) throw new AssertionError("Resource released twice: " + name);
                    }
                }
                final class FallbackResource extends Resource { FallbackResource() { super("default"); } }
                final class OverrideResource extends Resource { OverrideResource() { super("override"); } }
                final class SharedResource extends Resource { SharedResource() { super("shared"); } }

                default FallbackResource fallbackResource() { return new FallbackResource(); }
                default OverrideResource overrideResource() { return new OverrideResource(); }
                default SharedResource sharedResource() { return new SharedResource(); }

                default Boolean config() { return CALLS.getAndIncrement() %% 2 == 0; }

                @Tag(%1$s.class)
                default GraphCondition enabled(Boolean config) {
                    return config ? new %2$s() : new %1$s();
                }

                @Root
                @DefaultComponent
                default SwitchingRoot defaultRoot(FallbackResource resource, SharedResource shared) {
                    if (CALLS.get() == 1) {
                        throw new AssertionError("Default factory ran while the override was selected");
                    }
                    return service("default");
                }

                @Root
                @Conditional(tag = %1$s.class)
                default SwitchingRoot overrideRoot(OverrideResource resource, SharedResource shared) { return service("override"); }

                private SwitchingRoot service(String name) {
                    return new SwitchingRoot() {
                        public void init() {
                            if (!ACTIVE.compareAndSet(null, name)) {
                                throw new AssertionError("Overlapping roots");
                            }
                            if (CALLS.get() == 4 || CALLS.get() == 7) {
                                throw new IllegalStateException("Start failed");
                            }
                        }

                        public void release() {
                            if (!ACTIVE.compareAndSet(name, null)) {
                                throw new AssertionError("Released root twice: " + name);
                            }
                        }

                        public String toString() { return name; }
                    };
                }
            }
            """.formatted(FAILED, MatchesCondition.class.getCanonicalName()));
        var live = (java.util.Set<?>) compileResult.loadClass("ExampleApplication").getField("LIVE").get(null);
        var graph = draw.copy().init();
        Assertions.assertThat(live).isEqualTo(java.util.Set.of("override", "shared"));
        var nodes = graph.draw().getNodes();
        var config = nodes.stream().filter(n -> n.type().equals(Boolean.class)).findFirst().orElseThrow();
        var roots = nodes.stream().filter(n -> n.type().getTypeName().endsWith("$SwitchingRoot")).toList();
        var override = roots.stream().filter(n -> {
            try { return graph.get(n).toString().equals("override"); }
            catch (IllegalStateException _) { return false; }
        }).findFirst().orElseThrow();
        var fallback = roots.stream().filter(n -> n != override).findFirst().orElseThrow();
        Assertions.assertThatThrownBy(() -> graph.get(fallback)).hasMessageContaining("condition failed");

        graph.refresh(config);
        Assertions.assertThat(graph.get(fallback).toString()).isEqualTo("default");
        Assertions.assertThat(live).isEqualTo(java.util.Set.of("default", "shared"));
        Assertions.assertThatThrownBy(() -> graph.get(override)).hasMessageContaining("condition failed");
        graph.refresh(config);
        Assertions.assertThat(graph.get(override).toString()).isEqualTo("override");

        Assertions.assertThatThrownBy(() -> graph.refresh(config)).hasMessageContaining("Start failed");
        Assertions.assertThat(live).isEqualTo(java.util.Set.of("shared"));
        Assertions.assertThatThrownBy(() -> graph.get(fallback)).hasMessageContaining("condition failed");
        Assertions.assertThatThrownBy(() -> graph.get(override)).hasMessageContaining("condition failed");
        graph.refresh(config);
        Assertions.assertThat(graph.get(override).toString()).isEqualTo("override");
        graph.refresh(config);
        Assertions.assertThat(graph.get(fallback).toString()).isEqualTo("default");
        Assertions.assertThatThrownBy(() -> graph.refresh(config)).hasMessageContaining("Start failed");
        Assertions.assertThat(live).isEqualTo(java.util.Set.of("shared"));
        Assertions.assertThatThrownBy(() -> graph.get(fallback)).hasMessageContaining("condition failed");
        Assertions.assertThatThrownBy(() -> graph.get(override)).hasMessageContaining("condition failed");
        graph.refresh(config);
        Assertions.assertThat(graph.get(fallback).toString()).isEqualTo("default");
        graph.release();
        Assertions.assertThat(live).isEmpty();
    }

    @Test
    public void testRequiredSelectionSwitchesAmongThreeNodes() throws Exception {
        for (var withDefault : new boolean[]{false, true}) {
            var draw = compile("""
                @KoraApp
                public interface ExampleApplication {
                    java.util.concurrent.atomic.AtomicInteger CONFIG = new java.util.concurrent.atomic.AtomicInteger(1);
                    java.util.concurrent.atomic.AtomicReference<String> ACTIVE = new java.util.concurrent.atomic.AtomicReference<>();
                    java.util.concurrent.atomic.AtomicInteger ACTIVE_COUNT = new java.util.concurrent.atomic.AtomicInteger();
                    java.util.concurrent.atomic.AtomicInteger CONSUMERS = new java.util.concurrent.atomic.AtomicInteger();
                    interface Service extends Lifecycle {}
                    final class Consumer implements Lifecycle {
                        public void init() { CONSUMERS.incrementAndGet(); }
                        public void release() { CONSUMERS.decrementAndGet(); }
                    }
                    interface A extends Service {}
                    interface B {}
                    interface C {}
                    interface NeedsA {}
                    interface NeedsCResource {}
                    java.util.Set<String> LIVE = java.util.concurrent.ConcurrentHashMap.newKeySet();

                    class Resource implements Lifecycle {
                        private final String name;
                        Resource(String name) { this.name = name; }
                        public void init() {
                            if (!LIVE.add(name)) throw new AssertionError("Resource recreated: " + name);
                        }
                        public void release() {
                            if (!LIVE.remove(name)) throw new AssertionError("Resource released twice: " + name);
                        }
                    }
                    final class AResource extends Resource { AResource() { super("A"); } }
                    final class BResource extends Resource { BResource() { super("B"); } }
                    final class CResource extends Resource { CResource() { super("C"); } }
                    final class FallbackResource extends Resource { FallbackResource() { super("default"); } }
                    final class SharedResource extends Resource { SharedResource() { super("shared"); } }

                    default AResource aResource() { return new AResource(); }
                    default BResource bResource() { return new BResource(); }
                    default CResource cResource() { return new CResource(); }
                    default FallbackResource fallbackResource() { return new FallbackResource(); }
                    default SharedResource sharedResource() { return new SharedResource(); }

                    default Integer config() { return CONFIG.get(); }
                    @Tag(A.class)
                    default GraphCondition aEnabled(Integer config) { return () -> select(config, 1); }
                    @Tag(B.class)
                    default GraphCondition bEnabled(Integer config) { return () -> select(config, 2); }
                    @Tag(C.class)
                    default GraphCondition cEnabled(Integer config) { return () -> select(config, 4); }
                    @Tag(NeedsA.class)
                    default GraphCondition needsA(Integer config) { return () -> select(config, 8); }

                    @Conditional(tag = A.class)
                    default A a(AResource resource, SharedResource shared) { return service("A", false); }
                    @Conditional(tag = B.class)
                    default Service b(Integer config, BResource resource, SharedResource shared) { return service("B", (config & 16) != 0); }
                    @Conditional(tag = C.class)
                    default Service c(CResource resource, SharedResource shared) { return service("C", false); }

                    %s

                    @Root
                    default String selected(Service service, All<Service> all) {
                        var values = new java.util.ArrayList<Service>();
                        all.forEach(values::add);
                        if (!values.equals(java.util.List.of(service))) {
                            throw new AssertionError("Unexpected collection: " + values);
                        }
                        return service.toString();
                    }

                    @Root
                    default Consumer consumer(Service service) { return new Consumer(); }

                    @Root
                    @Conditional(tag = NeedsA.class)
                    default Long concrete(A a) { return 1L; }

                    @Tag(NeedsCResource.class)
                    default GraphCondition needsCResource(Integer config) { return () -> select(config, 32); }

                    @Root
                    @Conditional(tag = NeedsCResource.class)
                    default Double independent(CResource resource) { return 1.0; }

                    private static GraphCondition.ConditionResult select(int config, int mask) {
                        return (config & mask) != 0 ? GraphCondition.ConditionResult.matched("on")
                            : GraphCondition.ConditionResult.failed("off");
                    }

                    private static A service(String name, boolean fail) {
                        return new A() {
                            public void init() {
                                if (ACTIVE.get() == null && CONSUMERS.get() > 0) throw new AssertionError("Previous consumer still active");
                                if (ACTIVE.get() != null && !name.equals(ACTIVE.get())) throw new AssertionError("Overlap");
                                ACTIVE.set(name);
                                ACTIVE_COUNT.incrementAndGet();
                                if (fail) throw new IllegalStateException("Start failed");
                            }
                            public void release() {
                                if (!name.equals(ACTIVE.get())) throw new AssertionError("Double release");
                                if (ACTIVE_COUNT.decrementAndGet() == 0) ACTIVE.set(null);
                            }
                            public String toString() { return name; }
                        };
                    }
                }
                """.formatted(withDefault ? "@DefaultComponent default Service fallback(FallbackResource resource, SharedResource shared) { return service(\"default\", false); }" : ""));
            var app = compileResult.loadClass("ExampleApplication");
            var config = (java.util.concurrent.atomic.AtomicInteger) app.getField("CONFIG").get(null);
            var active = (java.util.concurrent.atomic.AtomicReference<?>) app.getField("ACTIVE").get(null);
            var live = (java.util.Set<?>) app.getField("LIVE").get(null);
            var graph = draw.copy().init();
            Assertions.assertThat(live).isEqualTo(java.util.Set.of("A", "shared"));
            var sharedNode = graph.draw().getNodes().stream().filter(n -> n.type().getTypeName().endsWith("$SharedResource")).findFirst().orElseThrow();
            var shared = graph.get(sharedNode);
            var configNode = graph.draw().getNodes().stream().filter(n -> n.type().equals(Integer.class)).findFirst().orElseThrow();
            var selected = graph.draw().getNodes().stream().filter(n -> n.type().equals(String.class)).findFirst().orElseThrow();

            config.set(9);
            graph.refresh(configNode);
            Assertions.assertThat(graph.get(selected)).isEqualTo("A");
            var localNode = graph.draw().getNodes().stream().filter(n -> n.type().getTypeName().endsWith("$A")).findFirst().orElseThrow();
            var local = graph.get(localNode);
            graph.refresh(configNode);
            Assertions.assertThat(graph.get(localNode)).isSameAs(local);
            config.set(10);
            Assertions.assertThatThrownBy(() -> graph.refresh(configNode)).hasMessageContaining("Required dependency");
            Assertions.assertThat(active.get()).isEqualTo("A");
            config.set(3);
            Assertions.assertThatThrownBy(() -> graph.refresh(configNode)).hasMessageContaining("More than one conditional");
            Assertions.assertThat(active.get()).isEqualTo("A");
            config.set(2);
            graph.refresh(configNode);
            Assertions.assertThat(graph.get(selected)).isEqualTo("B");
            Assertions.assertThat(live).isEqualTo(java.util.Set.of("B", "shared"));
            config.set(4);
            graph.refresh(configNode);
            Assertions.assertThat(graph.get(selected)).isEqualTo("C");
            Assertions.assertThat(live).isEqualTo(java.util.Set.of("C", "shared"));
            var cResourceNode = graph.draw().getNodes().stream().filter(n -> n.type().getTypeName().endsWith("$CResource")).findFirst().orElseThrow();
            var cResource = graph.get(cResourceNode);
            config.set(33);
            graph.refresh(configNode);
            Assertions.assertThat(graph.get(selected)).isEqualTo("A");
            Assertions.assertThat(graph.get(cResourceNode)).isSameAs(cResource);
            Assertions.assertThat(live).isEqualTo(java.util.Set.of("A", "C", "shared"));
            config.set(4);
            graph.refresh(configNode);
            Assertions.assertThat(live).isEqualTo(java.util.Set.of("C", "shared"));
            config.set(0);
            if (withDefault) {
                graph.refresh(configNode);
                Assertions.assertThat(graph.get(selected)).isEqualTo("default");
                Assertions.assertThat(live).isEqualTo(java.util.Set.of("default", "shared"));
            } else {
                Assertions.assertThatThrownBy(() -> graph.refresh(configNode)).hasMessageContaining("None of conditional");
                Assertions.assertThat(active.get()).isEqualTo("C");
            }
            config.set(18);
            Assertions.assertThatThrownBy(() -> graph.refresh(configNode)).hasMessageContaining("Start failed");
            Assertions.assertThat(active.get()).isNull();
            Assertions.assertThat(live).isEqualTo(java.util.Set.of("shared"));
            config.set(1);
            graph.refresh(configNode);
            Assertions.assertThat(graph.get(selected)).isEqualTo("A");
            Assertions.assertThat(live).isEqualTo(java.util.Set.of("A", "shared"));
            Assertions.assertThat(graph.get(sharedNode)).isSameAs(shared);
            graph.release();
            Assertions.assertThat(live).isEmpty();
        }
    }
}
