package io.koraframework.kora.app.annotation.processor;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

public class PromisedProxyTest extends AbstractKoraAppTest {

    @Test
    public void proxyDelegatesInheritedAbstractMethods() throws Exception {
        assertThat(callThroughCycle("""
            interface First<T> {
                T get();
                Object same() throws java.io.IOException;
            }
            interface Second {
                String same() throws java.sql.SQLException;
            }
            interface Forward extends First<String>, Second {}
            interface Backward extends Second, First<String> {}
            abstract class Base {
                public abstract Object same() throws Exception;
            }
            abstract class Target extends Base implements Forward, Backward {}
            static Target createTarget() {
                return new Target() {
                    public String get() { return "get"; }
                    public String same() { return "same"; }
                };
            }
            """, "target.get() + target.same()")).isEqualTo("getsame");
    }

    @Test
    public void finalAndInheritedMethodsRunOnProxyAndAreReportedAsWarning() throws Exception {
        assertThat(callThroughCycle("""
            class Base {
                public String inherited() { return "<" + value() + ">"; }
                public String value() { return "base"; }
                public String value(String a, java.util.List<String> b) { return "base"; }
            }
            class Target extends Base {
                String value = "proxy";
                Target(String... args) {}
                public static void create() {}
                public final String declared() { return "[" + value() + "]"; }
                public String value() { return value; }
                public String value(int a) { return value; }
            }
            static Target createTarget() {
                var target = new Target();
                target.value = "component";
                return target;
            }
            """, "target.inherited() + target.declared()")).isEqualTo("<component>[component]");

        assertThat(compileResult.warnings())
            .extracting(w -> w.getMessage(Locale.US))
            .filteredOn(w -> w.contains("does not delegate some methods"))
            .singleElement().asString()
            .contains("type:    " + testPackage() + ".ExampleApplication.Target\n")
            .contains("ExampleApplication.Base#inherited()\n")
            .contains("ExampleApplication.Base#value(String, List<String>)\n")
            .contains("ExampleApplication.Target#declared()\n")
            .doesNotContain("Target#value")
            .doesNotContain("Base#value()");
    }

    @Test
    public void baseClassMethodThatAlsoComesFromInterfaceIsKept() throws Exception {
        assertThat(callThroughCycle("""
            interface Named {
                Object name();
            }
            class Base {
                public String name() { return "name"; }
                public void init() {}
                public void release() {}
                public void close() {}
            }
            class Target extends Base implements Named, Lifecycle, AutoCloseable {
                public String value() { return "value"; }
            }
            static Target createTarget() { return new Target(); }
            """, "target.value() + target.name()")).isEqualTo("valuename");
    }

    @Test
    public void baseClassMethodCanBeCalledBeforeComponentExists() throws Exception {
        assertThat(callThroughCycle("""
            class Base implements Lifecycle {
                Base() { hook(); }
                public void hook() {}
                public final void init() { doInit(); }
                public final void release() {}
                public void doInit() {}
            }
            class Target extends Base {
                public String value() { return "value"; }
            }
            static Target createTarget() { return new Target(); }
            """, "target.value()")).isEqualTo("value");
    }

    @Test
    public void baseClassMethodThatCannotBeOverriddenInGeneratedCodeIsKept() throws Exception {
        assertThat(callThroughCycle("""
            class Base<T> {
                public native int nativeMethod();
                public <R> R generic(java.util.List<R> list) { return null; }
            }
            @SuppressWarnings("rawtypes")
            class Target extends Base {
                public String value() { return "value"; }
            }
            static Target createTarget() { return new Target(); }
            """, "target.value()")).isEqualTo("value");
    }

    @Test
    public void graphCallsLifecycleAndRefreshOfComponentOnce() throws Exception {
        assertThat(callThroughCycle("""
            interface Target extends Lifecycle, RefreshListener {
                String calls();
            }
            static Target createTarget() {
                return new Target() {
                    private final StringBuilder calls = new StringBuilder();
                    public void init() { calls.append("init;"); }
                    public void release() {}
                    public void graphRefreshed() { calls.append("refreshed;"); }
                    public String calls() { return calls.toString(); }
                };
            }
            """, "target.calls()")).isEqualTo("init;refreshed;");

        assertThat(compileResult.warnings())
            .extracting(w -> w.getMessage(Locale.US))
            .filteredOn(w -> w.contains("ignores calls to lifecycle methods"))
            .singleElement().asString()
            .contains("Lifecycle#init()\n")
            .contains("Lifecycle#release()\n");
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
                    public Object call() throws Exception { return %s; }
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
