package io.koraframework.kafka.annotation.processor.consumer;

import org.apache.kafka.common.serialization.Deserializer;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import io.koraframework.application.graph.ValueOf;
import io.koraframework.common.annotation.Tag;
import io.koraframework.kafka.common.consumer.ConsumerAwareRebalanceListener;
import io.koraframework.kafka.common.consumer.KafkaListenerConfig;
import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerTelemetryFactory;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

public class KafkaListenerRecordsTest extends AbstractKafkaListenerAnnotationProcessorTest {
    @Test
    public void testProcessRecords() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(ConsumerRecords<byte[], String> event) {
                }
            }
            """)
            .recordsHandler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> i
            .assertRecords(0)
            .hasSize(1)
            .hasRecord(0, v -> v
                .hasKey("test".getBytes())
                .hasValue("test-value")
            )
        );
        handler.handle(errorKey("test-value"), i -> i
            .assertRecords(0)
            .hasSize(1)
            .hasRecord(0, v -> v
                .hasKeyError()
                .hasValue("test-value")
            )
        );
        handler.handle(errorValue("test".getBytes()), i -> i
            .assertRecords(0)
            .hasSize(1)
            .hasRecord(0, v -> v
                .hasKey("test".getBytes())
                .hasValueError()
            )
        );
    }

    @Test
    public void testProcessRecordsWithTag() throws NoSuchMethodException {
        compile("""
            import io.koraframework.common.annotation.Tag;public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(ConsumerRecords<@Tag(KafkaListenerClass.class) byte[], @Tag(String.class) String> event) {
                }
            }
            """)
            .recordsHandler(byte[].class, String.class);

        compileResult.assertSuccess();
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
    public void testProcessRecordsAnyKeyType() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(ConsumerRecords<?, String> event) {
                }
            }
            """)
            .recordsHandler(byte[].class, String.class);

        handler.handle(record("test".getBytes(), "test-value"), i -> i
            .assertRecords(0)
            .hasSize(1)
            .hasRecord(0, v -> v
                .hasKey("test".getBytes())
                .hasValue("test-value")
            )
        );
    }

    @Test
    public void testProcessRecordsAndConsumer() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(Consumer<?, ?> consumer, ConsumerRecords<String, String> event) {
                }
            }
            """)
            .recordsHandler(String.class, String.class);

        handler.handle(record("test", "test-value"), i -> i
            .assertConsumer(0)
            .assertRecords(1)
            .hasSize(1)
            .hasRecord(0, v -> v
                .hasKey("test")
                .hasValue("test-value")
            )
        );
    }

    @Test
    public void testProcessRecordsThrowsCheckedException() {
        var handler = compile("""
            public class KafkaListenerClass {
                @KafkaListener("test.config.path")
                public void process(ConsumerRecords<String, String> event) throws java.sql.SQLException {
                    throw new java.sql.SQLException("test");
                }
            }
            """)
            .recordsHandler(String.class, String.class);

        handler.handle(record("test", "test-value"), SQLException.class);
    }
}
