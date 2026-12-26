package io.koraframework.kora.app.annotation.processor;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

public class PromisedProxyTest extends AbstractKoraAppTest {

    @Test
    public void proxyDelegatesMethodsInheritedFromBaseType() throws Exception {
        assertThat(callThroughCycle("""
            class Base {
                String value = "proxy";
                public String base() { return value; }
            }
            class Target extends Base {
                public static String create() { return "static"; }
            }
            static Target createTarget() {
                var target = new Target();
                target.value = "component";
                return target;
            }
            """, "target.base()")).isEqualTo("component");
    }

    @Test
    public void proxyImplementsMethodsOfSuperInterfaces() throws Exception {
        assertThat(callThroughCycle("""
            interface First<T> {
                T get();
                Object same();
            }
            interface Second {
                String same();
            }
            interface Target extends First<String>, Second {}
            static Target createTarget() {
                return new Target() {
                    public String get() { return "get"; }
                    public String same() { return "same"; }
                };
            }
            """, "target.get() + target.same()")).isEqualTo("getsame");
    }

    @Test
    public void proxySkipsNonPublicMethodsInheritedFromOtherPackage() throws Exception {
        assertThat(callThroughCycle("""
            @SuppressWarnings("deprecation")
            class Target extends java.util.Observable {}
            static Target createTarget() {
                var target = new Target();
                target.addObserver((o, arg) -> {});
                return target;
            }
            """, "target.countObservers()")).isEqualTo(1);
    }

    @Test
    public void finalMethodRunsOnProxyAndIsReportedAsWarning() throws Exception {
        assertThat(callThroughCycle("""
            interface WithName {
                String name();
            }
            class Base {
                public final String name() { return "name"; }
                public final String template() { return "<" + value() + ">"; }
                public String value() { return "base"; }
            }
            class Target extends Base implements WithName {
                String value = "proxy";
                Target(String... args) {}
                public String value() { return value; }
            }
            static Target createTarget() {
                var target = new Target();
                target.value = "component";
                return target;
            }
            """, "target.template()")).isEqualTo("<component>");

        assertThat(compileResult.warnings())
            .extracting(w -> w.getMessage(Locale.US))
            .filteredOn(w -> w.contains("does not delegate final methods"))
            .singleElement().asString()
            .contains("ExampleApplication.Target")
            .contains("name()")
            .contains("template()");
    }

    @Test
    public void graphCallsLifecycleAndRefreshOfComponentOnce() throws Exception {
        assertThat(callThroughCycle("""
            class Base implements Lifecycle, RefreshListener {
                final StringBuilder calls = new StringBuilder();
                public void init() { calls.append("init;"); }
                public void release() {}
                public void graphRefreshed() { calls.append("refreshed;"); }
                public String calls() { return calls.toString(); }
            }
            class Target extends Base {}
            static Target createTarget() { return new Target(); }
            """, "target.calls()")).isEqualTo("init;refreshed;");
    }

    /**
     * Compiles a graph where {@code Target} and {@code Consumer} depend on each other, so {@code Consumer} gets a proxy of {@code Target}.
     *
     * @return result of the expression evaluated in {@code Consumer} after the graph is initialized
     */
    private Object callThroughCycle(String targetSource, String expression) throws Exception {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                %s

                class Consumer {
                    private final Target target;
                    public Consumer(Target target) { this.target = target; }
                    public Object call() { return %s; }
                }

                @Root
                default Target target(Consumer consumer) { return createTarget(); }

                default Consumer consumer(Target target) { return new Consumer(target); }
            }
            """.formatted(targetSource, expression));
        var consumerClass = loadClass("ExampleApplication$Consumer");
        var graph = draw.init();
        try {
            var consumer = draw.getNodes().stream().<Object>map(graph::get).filter(consumerClass::isInstance).findFirst().orElseThrow();
            return consumerClass.getMethod("call").invoke(consumer);
        } finally {
            graph.release();
        }
    }
}
