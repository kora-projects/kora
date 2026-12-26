package io.koraframework.kafka.annotation.processor.consumer;

import org.apache.kafka.common.serialization.Deserializer;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import io.koraframework.application.graph.ValueOf;
import io.koraframework.common.annotation.Tag;
import io.koraframework.kafka.common.consumer.ConsumerAwareRebalanceListener;
import io.koraframework.kafka.common.consumer.KafkaListenerConfig;
import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerTelemetryFactory;
import io.koraframework.kafka.common.exceptions.RecordKeyDeserializationException;
import io.koraframework.kafka.common.exceptions.RecordValueDeserializationException;
import org.mockito.Mockito;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class KafkaListenerKeyAndValueTest extends AbstractKafkaListenerAnnotationProcessorTest {

    @Test
    public void testProcessValue() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String value) {
                }
            }
            """)
            .handler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> i.assertValue(0, "test-value"));

        handler.handle(errorKey("test-value"), i -> i.assertValue(0, "test-value"));

        handler.handle(errorValue(), RecordValueDeserializationException.class);
    }

    @Test
    public void testProcessValueWithTaggedListener() {
        var handler = compile(String.class, """
            public class KafkaListenerClass {
                @KafkaListener(value = "test.config.path", tag = String.class)
                public void process(String value) {
                }
            }
            """)
            .handler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> i.assertValue(0, "test-value"));

        handler.handle(errorKey("test-value"), i -> i.assertValue(0, "test-value"));

        handler.handle(errorValue(), RecordValueDeserializationException.class);
    }

    @Test
    public void testProcessValueWithTag() throws NoSuchMethodException {
        compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(@io.koraframework.common.annotation.Tag(KafkaListenerClass.class) String value) {
                }
            }
            """);
        compileResult.assertSuccess();
        var module = compileResult.loadClass("KafkaListenerClassModule");
        var container = module.getMethod("kafkaListenerClassProcessContainer", KafkaListenerConfig.class, ValueOf.class, Deserializer.class, Deserializer.class, KafkaConsumerTelemetryFactory.class, ConsumerAwareRebalanceListener.class);
        var valueDeserializer = container.getParameters()[3];

        var valueTag = valueDeserializer.getAnnotation(Tag.class);

        assertThat(valueTag).isNotNull()
            .extracting(Tag::value, InstanceOfAssertFactories.type(Class.class))
            .isEqualTo(compileResult.loadClass("KafkaListenerClass"));
    }

    @Test
    public void testProcessKeyAndValue() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String key, String value) {
                }
            }
            """)
            .handler(String.class, String.class);

        handler.handle(record("test", "test-value"), i -> {
            i.assertKey(0, "test");
            i.assertValue(1, "test-value");
        });

        handler.handle(errorKey(""), RecordKeyDeserializationException.class);
        handler.handle(errorValue(), RecordValueDeserializationException.class);
    }

    @Test
    public void testProcessKeyAndValueWithTag() throws NoSuchMethodException {
        compile("""
            import io.koraframework.common.annotation.Tag;public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(@Tag(KafkaListenerClass.class) String key, @Tag(String.class) String value) {
                }
            }
            """);
        var module = compileResult.loadClass("KafkaListenerClassModule");
        var container = module.getMethod("kafkaListenerClassProcessContainer", KafkaListenerConfig.class, ValueOf.class, Deserializer.class, Deserializer.class, KafkaConsumerTelemetryFactory.class, ConsumerAwareRebalanceListener.class);
        var keyDeserializer = container.getParameters()[2];
        var valueDeserializer = container.getParameters()[3];

        var keyTag = keyDeserializer.getAnnotation(Tag.class);
        var valueTag = valueDeserializer.getAnnotation(Tag.class);

        assertThat(keyTag).isNotNull()
            .extracting(Tag::value, InstanceOfAssertFactories.type(Class.class))
            .isEqualTo(compileResult.loadClass("KafkaListenerClass"));
        assertThat(valueTag).isNotNull()
            .extracting(Tag::value, InstanceOfAssertFactories.type(Class.class))
            .isEqualTo(String.class);
    }

    @Test
    public void testProcessValueAndValueException() {
        var handler = compile("""
            import io.koraframework.kafka.common.exceptions.RecordValueDeserializationException;public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String value, RecordValueDeserializationException exception) {
                }
            }
            """)
            .handler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> {
            i.assertValue(0, "test-value");
            i.assertNoException(1);
        });

        handler.handle(errorKey("test-value"), i -> {
            i.assertValue(0, "test-value");
            i.assertNoException(1);
        });

        handler.handle(errorValue(), i -> {
            i.assertNoValue(0);
            i.assertValueException(1);
        });
    }

    @Test
    public void testProcessValueAndException() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String value, Exception exception) {
                }
            }
            """)
            .handler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> {
            i.assertValue(0, "test-value");
            i.assertNoException(1);
        });

        handler.handle(errorKey("test-value"), i -> {
            i.assertValue(0, "test-value");
            i.assertNoException(1);
        });

        handler.handle(errorValue(), i -> {
            i.assertNoValue(0);
            i.assertValueException(1);
        });
    }

    @Test
    public void testProcessKeyValueAndException() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String key, String value, Exception exception) {
                }
            }
            """)
            .handler(String.class, String.class);

        handler.handle(record("test", "test-value"), i -> {
            i.assertKey(0, "test");
            i.assertValue(1, "test-value");
            i.assertNoException(2);
        });

        handler.handle(errorKey("test-value"), i -> {
            i.assertNoKey(0);
            i.assertNoValue(1);
            i.assertKeyException(2);
        });

        handler.handle(errorValue(), i -> {
            i.assertNoKey(0);
            i.assertNoValue(1);
            i.assertValueException(2);
        });
    }

    @Test
    public void testProcessValueAndHeaders() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String value, Headers headers) {
                }
            }
            """)
            .handler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> {
            i.assertValue(0, "test-value");
            i.assertHeadersIsEmpty(1);
        });

        handler.handle(errorKey("test-value"), i -> {
            i.assertValue(0, "test-value");
            i.assertHeadersIsEmpty(1);
        });

        handler.handle(errorValue(), RecordValueDeserializationException.class);
    }

    @Test
    public void testProcessKeyAndValueAndHeaders() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String key, String value, Headers headers) {
                }
            }
            """)
            .handler(String.class, String.class);

        handler.handle(record("test", "test-value"), i -> {
            i.assertKey(0, "test");
            i.assertValue(1, "test-value");
        });

        handler.handle(errorKey(""), RecordKeyDeserializationException.class);
        handler.handle(errorValue(), RecordValueDeserializationException.class);
    }

    @Test
    public void testProcessKeyValueHeaderAndException() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String key, String value, Headers headers, Exception exception) {
                }
            }
            """)
            .handler(String.class, String.class);

        handler.handle(record("test", "test-value"), i -> {
            i.assertKey(0, "test");
            i.assertValue(1, "test-value");
            i.assertHeadersIsEmpty(2);
            i.assertNoException(3);
        });

        handler.handle(errorKey("test-value"), i -> {
            i.assertNoKey(0);
            i.assertNoValue(1);
            i.assertHeadersIsEmpty(2);
            i.assertKeyException(3);
        });

        handler.handle(errorValue(), i -> {
            i.assertNoKey(0);
            i.assertNoValue(1);
            i.assertHeadersIsEmpty(2);
            i.assertValueException(3);
        });
    }

    @Test
    public void testProcessValueAndConsumer() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(Consumer<?, ?> consumer, String value, Exception exception) {
                }
            }
            """)
            .handler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> {
            i.assertConsumer(0);
            i.assertValue(1, "test-value");
            i.assertNoException(2);
        });

        handler.handle(errorKey("test-value"), i -> {
            i.assertConsumer(0);
            i.assertValue(1, "test-value");
            i.assertNoException(2);
        });

        handler.handle(errorValue(), i -> {
            i.assertConsumer(0);
            i.assertNoValue(1);
            i.assertValueException(2);
        });
    }

    @Test
    public void testProcessKeyValueHeadersAndConsumer() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(Consumer<?, ?> consumer, String key, String value, Headers headers, Exception exception) {
                }
            }
            """)
            .handler(String.class, String.class);

        handler.handle(record("test", "test-value"), i -> {
            i.assertConsumer(0);
            i.assertKey(1, "test");
            i.assertValue(2, "test-value");
            i.assertHeadersIsEmpty(3);
            i.assertNoException(4);
        });

        handler.handle(errorKey("test-value"), i -> {
            i.assertConsumer(0);
            i.assertNoKey(1);
            i.assertNoValue(2);
            i.assertHeadersIsEmpty(3);
            i.assertKeyException(4);
        });

        handler.handle(errorValue(), i -> {
            i.assertConsumer(0);
            i.assertNoKey(1);
            i.assertNoValue(2);
            i.assertHeadersIsEmpty(3);
            i.assertValueException(4);
        });
    }

    @Test
    public void testProcessValueAndKeyException() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String value, @Nullable RecordKeyDeserializationException keyException, @Nullable RecordValueDeserializationException valueException) {
                }
            }
            """)
            .handler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> {
            i.assertValue(0, "test-value");
            i.assertNoException(1);
            i.assertNoException(2);
        });

        handler.handle(errorValue(), i -> {
            i.assertNoValue(0);
            i.assertNoException(1);
            i.assertValueException(2);
        });
    }

    @Test
    public void testProcessKeyAndValueThrowsCheckedException() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String key, String value) throws java.io.IOException {
                    throw new java.io.IOException("test");
                }
            }
            """)
            .handler(String.class, String.class);

        handler.handle(record("test", "test-value"), IOException.class);
    }

    @Test
    public void testListenerTelemetryName() throws Exception {
        compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(String value) {
                }
            }
            """);
        var moduleClass = compileResult.loadClass("KafkaListenerClassModule");
        var container = moduleClass.getMethod("kafkaListenerClassProcessContainer", KafkaListenerConfig.class, ValueOf.class, Deserializer.class, Deserializer.class, KafkaConsumerTelemetryFactory.class, ConsumerAwareRebalanceListener.class);
        var module = Proxy.newProxyInstance(moduleClass.getClassLoader(), new Class[]{moduleClass}, (proxy, method, args) -> InvocationHandler.invokeDefault(proxy, method, args));
        var telemetryFactory = Mockito.mock(KafkaConsumerTelemetryFactory.class);
        when(telemetryFactory.get(any(), any(), any(), any())).thenThrow(new IllegalStateException("stop"));

        assertThatThrownBy(() -> container.invoke(module, Mockito.mock(KafkaListenerConfig.class), null, null, null, telemetryFactory, null))
            .hasRootCauseMessage("stop");

        verify(telemetryFactory).get(eq("test.config.path"), eq(testPackage() + ".KafkaListenerClass.process"), any(), any());
    }
}
