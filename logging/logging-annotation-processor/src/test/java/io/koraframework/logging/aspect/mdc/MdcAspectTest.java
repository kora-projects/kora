package io.koraframework.logging.aspect.mdc;

import org.intellij.lang.annotations.Language;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import io.koraframework.annotation.processor.common.CompileResult;
import io.koraframework.aop.annotation.processor.AopAnnotationProcessor;
import io.koraframework.logging.common.MDC;
import io.koraframework.logging.common.arg.StructuredArgumentWriter;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static java.util.Collections.emptyMap;
import static java.util.stream.Collectors.toMap;
import static org.junit.jupiter.api.Assertions.*;

class MdcAspectTest extends AbstractMdcAspectTest {

    private static final MDCContextHolder CONTEXT_HOLDER = new MDCContextHolder();

    @ParameterizedTest
    @MethodSource("provideTestCases")
    void testMdc(@Language("java") String source) throws Exception {
        var aopProxy = compile(List.of(new AopAnnotationProcessor()), source);

        ScopedValue.where(MDC.VALUE, new MDC()).call(() -> {
            invokeMethod(aopProxy);

            final Map<String, String> context = extractMdcContextFromHolder();
            assertEquals(Map.of("key", "\"value\"", "key1", "\"value2\"", "123", "\"test\""), context);
            assertEquals(emptyMap(), currentMdcContext());

            return null;
        });
    }

    @Test
    void testMdcWithCode() throws Exception {
        var aopProxy = compile(
            List.of(new AopAnnotationProcessor()),
            """
                public class TestMdc {
                
                  private final MDCContextHolder mdcContextHolder;
                
                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }
                
                  @Mdc(key = "key", value = "${java.util.UUID.randomUUID().toString()}")
                  public Integer test(String s) {
                      mdcContextHolder.set(MDC.get().values());
                      return null;
                  }
                }
                """
        );

        ScopedValue.where(MDC.VALUE, new MDC()).call(() -> {
            invokeMethod(aopProxy);
            final Map<String, String> context = extractMdcContextFromHolder();
            final String value = context.get("key");
            assertNotNull(value);
            assertDoesNotThrow(() -> UUID.fromString(value.substring(1, value.length() - 1)));
            assertEquals(emptyMap(), currentMdcContext());
            return null;
        });
    }

    @Test
    void testGlobalMdc() throws Exception {
        var aopProxy = compile(
            List.of(new AopAnnotationProcessor()),
            """
                public class TestMdc {
                
                  private final MDCContextHolder mdcContextHolder;
                
                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }
                
                  @Mdc(key = "key", value = "value", global = true)
                  @Mdc(key = "key1", value = "value2")
                  public Integer test(@Mdc(key = "123", global = true) String s) {
                      mdcContextHolder.set(MDC.get().values());
                      return null;
                  }
                }
                """
        );

        ScopedValue.where(MDC.VALUE, new MDC()).call(() -> {
            invokeMethod(aopProxy);
            final Map<String, String> context = extractMdcContextFromHolder();
            assertEquals(Map.of("key", "\"value\"", "key1", "\"value2\"", "123", "\"test\""), context);
            assertEquals(Map.of("key", "\"value\"", "123", "\"test\""), currentMdcContext());
            return null;
        });

    }

    @Test
    void testMdcWithNotEmptyContext() throws Exception {
        var aopProxy = compile(
            List.of(new AopAnnotationProcessor()),
            """
                public class TestMdc {
                
                  private final MDCContextHolder mdcContextHolder;
                
                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }
                
                  @Mdc(key = "key", value = "value")
                  @Mdc(key = "key1", value = "value2")
                  public Integer test(@Mdc(key = "123") String s) {
                      mdcContextHolder.set(MDC.get().values());
                      return null;
                  }
                }
                """
        );

        ScopedValue.where(MDC.VALUE, new MDC()).call(() -> {
            MDC.put("key", "special-value");
            MDC.put("123", "special-123");

            invokeMethod(aopProxy);
            final Map<String, String> context = extractMdcContextFromHolder();
            assertEquals(Map.of("key", "\"value\"", "key1", "\"value2\"", "123", "\"test\""), context);
            assertEquals(Map.of("key", "\"special-value\"", "123", "\"special-123\""), currentMdcContext());
            return null;
        });
    }

    @Test
    void testMdcKeysThatAreNotIdentifiersAndRepeatedKey() throws Exception {
        var aopProxy = compile(
            List.of(new AopAnnotationProcessor()),
            """
                public class TestMdc {
                
                  private final MDCContextHolder mdcContextHolder;
                
                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }
                
                  @Mdc(key = "request-id", value = "value")
                  @Mdc(key = "k", value = "method")
                  public Integer test(@Mdc(key = "user.id") String s, @Mdc(key = "k") String k) {
                      mdcContextHolder.set(MDC.get().values());
                      return null;
                  }
                }
                """
        );

        aopProxy.assertSuccess();

        var generatedClass = aopProxy.loadClass("$TestMdc__AopProxy");
        var constructor = generatedClass.getConstructors()[0];
        final TestObject testObject = new TestObject(generatedClass, constructor.newInstance(CONTEXT_HOLDER));

        ScopedValue.where(MDC.VALUE, new MDC()).call(() -> {
            MDC.put("request-id", "special-value");
            MDC.put("k", "special-k");

            testObject.invoke("test", "user", "param");
            final Map<String, String> context = extractMdcContextFromHolder();
            assertEquals(Map.of("request-id", "\"value\"", "user.id", "\"user\"", "k", "\"param\""), context);
            assertEquals(Map.of("request-id", "\"special-value\"", "k", "\"special-k\""), currentMdcContext());
            return null;
        });
    }

    private static List<String> provideTestCases() {
        return sources(
            """
                import io.koraframework.logging.common.MDC;public class TestMdc {
                
                  private final MDCContextHolder mdcContextHolder;
                
                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }
                
                  @Mdc(key = "key", value = "value")
                  @Mdc(key = "key1", value = "value2")
                  public Integer test(@Mdc(key = "123") String s) {
                      mdcContextHolder.set(MDC.get().values());
                      return null;
                  }
                }
                """,
            """
                import io.koraframework.logging.common.MDC;public class TestMdc {
                
                  private final MDCContextHolder mdcContextHolder;
                
                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }
                
                  @Mdc(key = "key", value = "value")
                  @Mdc(key = "key1", value = "value2")
                  public void test(@Mdc("123") String s) {
                      mdcContextHolder.set(MDC.get().values());
                  }
                }
                """
        );
    }

    @Test
    void testMdcNonNativeParameterNonNull() throws Exception {
        var aopProxy = compile(
            List.of(new AopAnnotationProcessor()),
            """
                public class TestMdc {

                  private final MDCContextHolder mdcContextHolder;

                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }

                  public Integer test(@Mdc(key = "subscriptionId") java.util.UUID subscriptionId) {
                      mdcContextHolder.set(MDC.get().values());
                      return null;
                  }
                }
                """
        );

        aopProxy.assertSuccess();

        final UUID subscriptionId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var generatedClass = aopProxy.loadClass("$TestMdc__AopProxy");
        var constructor = generatedClass.getConstructors()[0];
        final TestObject testObject = new TestObject(generatedClass, constructor.newInstance(CONTEXT_HOLDER));

        ScopedValue.where(MDC.VALUE, new MDC()).call(() -> {
            testObject.invoke("test", subscriptionId);

            final Map<String, String> context = extractMdcContextFromHolder();
            assertEquals(Map.of("subscriptionId", "\"" + subscriptionId + "\""), context);
            assertEquals(emptyMap(), currentMdcContext());
            return null;
        });
    }

    @Test
    void testMdcNonNativeParameterNull() throws Exception {
        var aopProxy = compile(
            List.of(new AopAnnotationProcessor()),
            """
                public class TestMdc {

                  private final MDCContextHolder mdcContextHolder;

                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }

                  public Integer test(@Mdc(key = "subscriptionId") java.util.UUID subscriptionId) {
                      mdcContextHolder.set(MDC.get().values());
                      return null;
                  }
                }
                """
        );

        aopProxy.assertSuccess();

        var generatedClass = aopProxy.loadClass("$TestMdc__AopProxy");
        var constructor = generatedClass.getConstructors()[0];
        final TestObject testObject = new TestObject(generatedClass, constructor.newInstance(CONTEXT_HOLDER));

        ScopedValue.where(MDC.VALUE, new MDC()).call(() -> {
            testObject.invoke("test", (Object) null);

            final Map<String, String> context = extractMdcContextFromHolder();
            assertEquals(emptyMap(), context);
            assertEquals(emptyMap(), currentMdcContext());
            return null;
        });
    }

    @Test
    void testMdcNonNativePrimitiveParameter() throws Exception {
        var aopProxy = compile(
            List.of(new AopAnnotationProcessor()),
            """
                public class TestMdc {

                  private final MDCContextHolder mdcContextHolder;

                  public TestMdc(MDCContextHolder mdcContextHolder) {
                      this.mdcContextHolder = mdcContextHolder;
                  }

                  public Integer test(@Mdc(key = "amount") double amount) {
                      mdcContextHolder.set(MDC.get().values());
                      return null;
                  }
                }
                """
        );

        aopProxy.assertSuccess();

        var generatedClass = aopProxy.loadClass("$TestMdc__AopProxy");
        var constructor = generatedClass.getConstructors()[0];
        final TestObject testObject = new TestObject(generatedClass, constructor.newInstance(CONTEXT_HOLDER));

        ScopedValue.where(MDC.VALUE, new MDC()).call(() -> {
            testObject.invoke("test", 1.5d);

            final Map<String, String> context = extractMdcContextFromHolder();
            assertEquals(Map.of("amount", "\"1.5\""), context);
            assertEquals(emptyMap(), currentMdcContext());
            return null;
        });
    }

    @Test
    void testMdcWithoutBoundScope() throws Exception {
        var aopProxy = compile(
            List.of(new AopAnnotationProcessor()),
            """
                public class TestMdc {
                  public TestMdc(MDCContextHolder mdcContextHolder) {}

                  @Mdc(key = "op", value = "load")
                  public String test(@Mdc(key = "id") String id) {
                      return "c" + id;
                  }

                  @Mdc(key = "op", value = "run")
                  public void run(@Mdc(key = "id") String id) {}
                }
                """
        );
        aopProxy.assertSuccess();

        var generatedClass = aopProxy.loadClass("$TestMdc__AopProxy");
        var testObject = new TestObject(generatedClass, generatedClass.getConstructors()[0].newInstance(CONTEXT_HOLDER));

        assertFalse(MDC.VALUE.isBound());
        assertEquals("c1", testObject.<String>invoke("test", "1"));
        assertDoesNotThrow(() -> testObject.invoke("run", "1"));
    }

    private static void invokeMethod(CompileResult aopProxy) throws Exception {
        aopProxy.assertSuccess();

        var generatedClass = aopProxy.loadClass("$TestMdc__AopProxy");
        var constructor = generatedClass.getConstructors()[0];
        var params = new Object[constructor.getParameterCount()];
        params[0] = CONTEXT_HOLDER;
        final TestObject testObject = new TestObject(generatedClass, constructor.newInstance(params));

        testObject.invoke("test", "test");
    }

    private static Map<String, String> extractMdcContextFromHolder() {
        return toMdcContext(CONTEXT_HOLDER.get());
    }

    private static Map<String, String> currentMdcContext() {
        return toMdcContext(MDC.get().values());
    }

    private static Map<String, String> toMdcContext(Map<String, StructuredArgumentWriter> values) {
        return values.entrySet()
            .stream()
            .collect(toMap(
                Map.Entry::getKey,
                entry -> entry.getValue().writeToString()
            ));
    }
}
