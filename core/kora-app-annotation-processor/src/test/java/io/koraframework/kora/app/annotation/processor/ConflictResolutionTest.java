package io.koraframework.kora.app.annotation.processor;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

public class ConflictResolutionTest extends AbstractKoraAppTest {
    public static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    public static class LifecycleService implements io.koraframework.application.graph.Lifecycle {
        private final String name;

        public LifecycleService(String name) {
            this.name = name;
            EVENTS.add("create " + name);
        }

        @Override
        public void init() {EVENTS.add("init " + name);}

        @Override
        public void release() {}
    }

    @Test
    public void testMultipleComponentCandidates() {
        var result = compile(List.of(new KoraAppProcessor()), """
            public interface TestInterface {}
            """, """
            public class TestImpl1 implements TestInterface {}
            """, """
            public class TestImpl2 implements TestInterface {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default String root(TestInterface t) {return "";}
                default TestImpl1 testImpl1() { return new TestImpl1(); }
                default TestImpl2 testImpl2() { return new TestImpl2(); }
            }
            """);
        assertThat(result.isFailed()).isTrue();
    }

    @Test
    public void testDefaultComponentOverride() throws ClassNotFoundException {
        var draw = compile("""
            public interface TestInterface {}
            """, """
            public class TestImpl1 implements TestInterface {}
            """, """
            public class TestImpl2 implements TestInterface {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default String root(TestInterface t) {return "";}
                @DefaultComponent
                default TestImpl1 testImpl1() { return new TestImpl1(); }
                default TestImpl2 testImpl2() { return new TestImpl2(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);
        var g = draw.init();
        assertThat(g.get(draw.getNodes().get(0))).isInstanceOf(this.compileResult.loadClass("TestImpl2"));
    }

    @Test
    public void testDefaultComponentTemplateOverride() throws ClassNotFoundException {
        var draw = compile("""
            public interface TestInterface <T> {}
            """, """
            public class TestImpl1 <T> implements TestInterface<T> {}
            """, """
            public class TestImpl2 <T> implements TestInterface<T> {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default String root(TestInterface<String> t) {return "";}

                @DefaultComponent
                default <T> TestImpl1<T> testImpl1() { return new TestImpl1<>(); }
                default <T> TestImpl2<T> testImpl2() { return new TestImpl2<>(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);
        var g = draw.init();
        assertThat(g.get(draw.getNodes().get(0))).isInstanceOf(this.compileResult.loadClass("TestImpl2"));
    }

    @Test
    public void testDefaultComponentAnnotatedComponentUsedWhenNoOverride() throws ClassNotFoundException {
        var draw = compile("""
            public interface TestInterface {}
            """, """
            @Component
            @DefaultComponent
            public class DefaultTestImpl implements TestInterface {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(TestInterface t) {return t;}
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);

        var defaultImpl = this.compileResult.loadClass("DefaultTestImpl");
        var g = draw.init();
        assertThat(draw.getNodes())
            .extracting(g::get)
            .anySatisfy(value -> assertThat(value).isInstanceOf(defaultImpl));
    }

    @Test
    public void testDefaultComponentAnnotatedComponentOverrideByComponentClass() throws ClassNotFoundException {
        var draw = compile("""
            public interface TestInterface {}
            """, """
            @Component
            @DefaultComponent
            public class DefaultTestImpl implements TestInterface {}
            """, """
            @Component
            public class OverrideTestImpl implements TestInterface {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(TestInterface t) {return t;}
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);

        var defaultImpl = this.compileResult.loadClass("DefaultTestImpl");
        var overrideImpl = this.compileResult.loadClass("OverrideTestImpl");
        var g = draw.init();
        assertThat(draw.getNodes())
            .extracting(g::get)
            .anySatisfy(value -> assertThat(value).isInstanceOf(overrideImpl))
            .noneSatisfy(value -> assertThat(value).isInstanceOf(defaultImpl));
    }

    @Test
    public void testDefaultComponentAnnotatedComponentOverrideByFactoryMethod() throws ClassNotFoundException {
        var draw = compile("""
            public interface TestInterface {}
            """, """
            @Component
            @DefaultComponent
            public class DefaultTestImpl implements TestInterface {}
            """, """
            public class OverrideTestImpl implements TestInterface {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(TestInterface t) {return t;}

                default OverrideTestImpl testImpl() { return new OverrideTestImpl(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);

        var defaultImpl = this.compileResult.loadClass("DefaultTestImpl");
        var overrideImpl = this.compileResult.loadClass("OverrideTestImpl");
        var g = draw.init();
        assertThat(draw.getNodes())
            .extracting(g::get)
            .anySatisfy(value -> assertThat(value).isInstanceOf(overrideImpl))
            .noneSatisfy(value -> assertThat(value).isInstanceOf(defaultImpl));
    }

    @Test
    public void testDefaultComponentAnnotatedComponentOverrideBySameTagOnly() throws ClassNotFoundException {
        var draw = compile("""
            public interface TestInterface {}
            """, """
            public final class DefaultTag {}
            """, """
            public final class OverrideTag {}
            """, """
            @Component
            @DefaultComponent
            @Tag(DefaultTag.class)
            public class DefaultTestImpl implements TestInterface {}
            """, """
            @Component
            @Tag(OverrideTag.class)
            public class OverrideTestImpl implements TestInterface {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(@Tag(DefaultTag.class) TestInterface t) {return t;}
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);

        var defaultImpl = this.compileResult.loadClass("DefaultTestImpl");
        var overrideImpl = this.compileResult.loadClass("OverrideTestImpl");
        var g = draw.init();
        assertThat(draw.getNodes())
            .extracting(g::get)
            .anySatisfy(value -> assertThat(value).isInstanceOf(defaultImpl))
            .noneSatisfy(value -> assertThat(value).isInstanceOf(overrideImpl));
    }

    @Test
    public void testDefaultComponentAnnotatedComponentOverrideByComponentClassWithSameTag() throws ClassNotFoundException {
        var draw = compile("""
            public interface TestInterface {}
            """, """
            public final class TestTag {}
            """, """
            @Component
            @DefaultComponent
            @Tag(TestTag.class)
            public class DefaultTestImpl implements TestInterface {}
            """, """
            @Component
            @Tag(TestTag.class)
            public class OverrideTestImpl implements TestInterface {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(@Tag(TestTag.class) TestInterface t) {return t;}
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);

        var defaultImpl = this.compileResult.loadClass("DefaultTestImpl");
        var overrideImpl = this.compileResult.loadClass("OverrideTestImpl");
        var g = draw.init();
        assertThat(draw.getNodes())
            .extracting(g::get)
            .anySatisfy(value -> assertThat(value).isInstanceOf(overrideImpl))
            .noneSatisfy(value -> assertThat(value).isInstanceOf(defaultImpl));
    }

    @Test
    public void testDefaultComponentAnnotatedComponentOverrideByConditionalComponent() throws ClassNotFoundException {
        var draw = compile("""
            public interface TestInterface {}
            """, """
            @Component
            @DefaultComponent
            public class DefaultTestImpl implements TestInterface {}
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
            public class OverrideTestImpl implements TestInterface {}
            """, """
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(TestInterface t) {return t;}

                @Tag(io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition.class)
                default GraphCondition matches() { return new io.koraframework.kora.app.annotation.processor.ConditionalComponentTest.MatchesCondition(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(3);

        var defaultImpl = this.compileResult.loadClass("DefaultTestImpl");
        var overrideImpl = this.compileResult.loadClass("OverrideTestImpl");
        var g = draw.init();
        assertThat(draw.getNodes())
            .extracting(g::get)
            .anySatisfy(value -> assertThat(value).isInstanceOf(overrideImpl))
            .noneSatisfy(value -> assertThat(value).isInstanceOf(defaultImpl));
    }

    @Test
    public void testNonRootOverrideDoesNotReplaceDefaultRoot() {
        EVENTS.clear();
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication extends TestModule {
                default TestModule.Service userService() { return new TestModule.Service("user"); }
            }
            """, """
            @Module
            public interface TestModule {
                final class Service extends io.koraframework.kora.app.annotation.processor.ConflictResolutionTest.LifecycleService {
                    public Service(String name) { super(name); }
                }

                @Root
                @DefaultComponent
                default Service defaultService() { return new Service("default"); }
            }
            """);
        draw.init();
        assertThat(EVENTS).containsExactly("create default", "init default");
    }

    @Test
    public void testNonRootOverrideIsInjectedAlongsideDefaultRoot() {
        EVENTS.clear();
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication extends TestModule {
                @Root
                default String root(TestModule.Service service) { return service == null ? "missing" : "injected"; }

                default TestModule.Service userService() { return new TestModule.Service("user"); }
            }
            """, """
            @Module
            public interface TestModule {
                final class Service extends io.koraframework.kora.app.annotation.processor.ConflictResolutionTest.LifecycleService {
                    public Service(String name) { super(name); }
                }

                @Root
                @DefaultComponent
                default Service defaultService() { return new Service("default"); }
            }
            """);
        var graph = draw.init();
        var rootNode = draw.getNodes().stream().filter(n -> n.type().equals(String.class)).findFirst().orElseThrow();
        assertThat(graph.get(rootNode)).isEqualTo("injected");
        assertThat(EVENTS).containsExactlyInAnyOrder("create default", "init default", "create user", "init user");
    }

    @Test
    public void testDefaultRootComponentOverriddenByRootComponentIsNotCreated() {
        EVENTS.clear();
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication extends TestModule {
                @Root
                default TestModule.Service userService() { return new TestModule.Service("user"); }
            }
            """, """
            @Module
            public interface TestModule {
                final class Service extends io.koraframework.kora.app.annotation.processor.ConflictResolutionTest.LifecycleService {
                    public Service(String name) { super(name); }
                }

                @Root
                @DefaultComponent
                default Service defaultService() { return new Service("default"); }
            }
            """);
        draw.init();
        assertThat(EVENTS).containsExactly("create user", "init user");
    }

    @Test
    public void testDefaultRootComponentSurvivesDisabledOverride() {
        var failed = ConditionalComponentTest.FailedCondition.class.getCanonicalName();
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Tag(%1$s.class)
                default GraphCondition disabled() { return new %1$s(); }

                @Root
                @DefaultComponent
                default String defaultService() { return "default"; }

                @Root
                @Conditional(tag = %1$s.class)
                default String overrideService() { return "override"; }
            }
            """.formatted(failed));
        var graph = draw.init();
        var defaultNode = draw.getNodes().stream()
            .filter(node -> node.type().equals(String.class) && node.condition() == null)
            .findFirst().orElseThrow();
        assertThat(graph.get(defaultNode)).isEqualTo("default");
    }

    @Test
    public void testInheritedDiscoveredModuleRegistersEachFactoryOnce() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication extends Left, Right {
                @Root
                default String root(All<Integer> values) { return values.toString(); }
            }
            """, """
            @Module
            public interface Left extends Shared {}
            """, """
            @Module
            public interface Right extends Shared {}
            """, """
            @Module
            public interface Shared {
                @Root
                default Long eager() { return 1L; }

                default Integer ordinary() { return 2; }
            }
            """);
        var graph = draw.init();
        assertThat(draw.getNodes().stream().filter(n -> n.type().equals(Long.class)).map(graph::get).toList())
            .isEqualTo(java.util.List.of(1L));
        assertThat(draw.getNodes().stream().filter(n -> n.type().equals(Integer.class)).map(graph::get).toList())
            .isEqualTo(java.util.List.of(2));
    }

    @Test
    public void testAllOmitsDefaultRootWithUnconditionalOverride() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                @DefaultComponent
                default String defaultService() { return "default"; }

                default String overrideService() { return "override"; }

                @Root
                default Long root(All<String> values) {
                    var iterator = values.iterator();
                    if (!iterator.hasNext() || !iterator.next().equals("override") || iterator.hasNext()) {
                        throw new AssertionError("Expected exactly one override");
                    }
                    return 1L;
                }
            }
            """);
        var graph = draw.init();
        assertThat(draw.getNodes().stream().filter(n -> n.type().equals(String.class)).map(graph::get).toList())
            .hasSize(2);
    }
}
