package io.koraframework.kafka.annotation.processor.publisher;

import org.apache.kafka.common.serialization.Serializer;
import org.junit.jupiter.api.Test;
import io.koraframework.annotation.processor.common.AbstractAnnotationProcessorTest;
import io.koraframework.aop.annotation.processor.AopAnnotationProcessor;
import io.koraframework.common.annotation.Tag;
import io.koraframework.kafka.annotation.processor.producer.KafkaPublisherAnnotationProcessor;
import io.koraframework.kafka.common.producer.KafkaPublisherConfig;
import io.koraframework.kafka.common.producer.telemetry.KafkaPublisherTelemetryConfig;
import io.koraframework.kafka.common.producer.telemetry.KafkaPublisherTelemetryFactory;

import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

public class KafkaPublisherTest extends AbstractAnnotationProcessorTest {

    @Override
    protected String commonImports() {
        return super.commonImports() + """
            import io.koraframework.kafka.common.producer.TransactionalPublisher;
            import io.koraframework.kafka.common.annotation.KafkaPublisher;
            import io.koraframework.kafka.common.annotation.KafkaPublisher.Topic;
            import org.apache.kafka.clients.producer.ProducerRecord;
            import org.apache.kafka.common.header.Headers;
            import org.apache.kafka.common.header.Header;
            import org.apache.kafka.clients.producer.Callback;
            import org.apache.kafka.clients.producer.RecordMetadata;
            """;
    }

    @Test
    public void testPublisherWithRecord() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              void send(ProducerRecord<String, String> record);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testPublisherWithDefault() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              void send(ProducerRecord<String, String> record);
              default void send0(ProducerRecord<String, String> r1, ProducerRecord<String, String> r2) {
              }
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testPublisherWithStaticAndPrivateMethods() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(String value);
              default void sendTrimmed(String value) {
                send(trim(value));
              }
              static String normalize(String value) {
                return value.trim();
              }
              private String trim(String value) {
                return normalize(value);
              }
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testPublisherWithRecordAndCallback() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              void send(ProducerRecord<String, String> record, Callback callback);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testPublisherWithRecordWithKeyTag() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            import io.koraframework.common.annotation.Tag;@KafkaPublisher("test")
            public interface TestProducer {
              void send(ProducerRecord<@Tag(String.class) String, String> record);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_PublisherModule");
        assertThat(clazz).isNotNull();
        var m = clazz.getMethod("testProducer_PublisherFactory", KafkaPublisherTelemetryFactory.class, KafkaPublisherConfig.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class, Serializer.class);
        assertThat(m).isNotNull();
        assertThat(m.getParameters()[3].getAnnotationsByType(Tag.class)).isNotEmpty();
        assertThat(m.getParameters()[3].getAnnotationsByType(Tag.class)[0].value()).isEqualTo(String.class);
        assertThat(m.getParameters()[4].getAnnotationsByType(Tag.class)).isEmpty();
    }

    @Test
    public void testPublisherWithRecordWithValueTag() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            import io.koraframework.common.annotation.Tag;@KafkaPublisher("test")
            public interface TestProducer {
              void send(ProducerRecord<String, @Tag(String.class) String> record);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_PublisherModule");
        assertThat(clazz).isNotNull();
        var m = clazz.getMethod("testProducer_PublisherFactory", KafkaPublisherTelemetryFactory.class, KafkaPublisherConfig.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class, Serializer.class);
        assertThat(m).isNotNull();
        assertThat(m.getParameters()[3].getAnnotationsByType(Tag.class)).isEmpty();
        assertThat(m.getParameters()[4].getAnnotationsByType(Tag.class)).isNotEmpty();
        assertThat(m.getParameters()[4].getAnnotationsByType(Tag.class)[0].value()).isEqualTo(String.class);
    }

    @Test
    public void testPublisherWithValue() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testPublisherWithValueAndCallback() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test")
              void send(String value, Callback callback);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testPublisherWithValueAndHeaders() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(String value, Headers headers);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testPublisherWithValueWithTag() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            import io.koraframework.common.annotation.Tag;@KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(@Tag(String.class) String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_PublisherModule");
        var m = clazz.getMethod("testProducer_PublisherFactory", KafkaPublisherTelemetryFactory.class, KafkaPublisherConfig.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
        assertThat(m).isNotNull();
        assertThat(m.getParameters()[3].getAnnotationsByType(Tag.class)).isNotEmpty();
        assertThat(m.getParameters()[3].getAnnotationsByType(Tag.class)[0].value()).isEqualTo(String.class);
    }

    @Test
    public void testPublisherWithKeyAndValue() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(Long key, String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class, Serializer.class);
    }

    @Test
    public void testPublisherWithKeyAndValueAndHeaders() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(Long key, String value, Headers headers);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class, Serializer.class);
    }

    @Test
    public void testPublisherWithPrimitiveKeyAndValue() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(long key, int value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        var constructor = clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class, Serializer.class);
        assertThat(constructor.getGenericParameterTypes()[4].getTypeName()).isEqualTo("org.apache.kafka.common.serialization.Serializer<java.lang.Long>");
        assertThat(constructor.getGenericParameterTypes()[5].getTypeName()).isEqualTo("org.apache.kafka.common.serialization.Serializer<java.lang.Integer>");
    }

    @Test
    public void testPublisherWithKeyAndValueWithTag() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            import io.koraframework.common.annotation.Tag;@KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(Long key, @Tag(String.class) String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_PublisherModule");
        var m = clazz.getMethod("testProducer_PublisherFactory", KafkaPublisherTelemetryFactory.class, KafkaPublisherConfig.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class, Serializer.class);
        assertThat(m).isNotNull();
        assertThat(m.getParameters()[3].getAnnotationsByType(Tag.class)).isEmpty();
        assertThat(m.getParameters()[4].getAnnotationsByType(Tag.class)).isNotEmpty();
        assertThat(m.getParameters()[4].getAnnotationsByType(Tag.class)[0].value()).isEqualTo(String.class);
    }

    @Test
    public void testPublisherWithValueRelativeConfigPath() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic(".sendTopic")
              void send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testTxPublisher() {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(Long key, String value);
            }
            """, """
            @KafkaPublisher("test")
            public interface TxProducer extends TransactionalPublisher<TestProducer> {
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TxProducer_Impl");
        assertThat(clazz).isNotNull();
    }

    @Test
    public void testReturnVoid() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              void send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testReturnFuture() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              java.util.concurrent.Future<?> send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testReturnStageFuture() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              java.util.concurrent.CompletionStage<?> send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testReturnCompletableFuture() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              java.util.concurrent.CompletableFuture<?> send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testReturnRecordMetadata() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              RecordMetadata send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testReturnRecordMetadataFuture() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              java.util.concurrent.Future<RecordMetadata> send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testReturnRecordMetadataStageFuture() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              java.util.concurrent.CompletionStage<RecordMetadata> send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void testReturnRecordMetadataCompletableFuture() throws NoSuchMethodException {
        this.compile(List.of(new KafkaPublisherAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @Topic("test.sendTopic")
              java.util.concurrent.CompletableFuture<RecordMetadata> send(String value);
            }
            """);
        this.compileResult.assertSuccess();
        var clazz = this.compileResult.loadClass("$TestProducer_Impl");
        assertThat(clazz).isNotNull();
        clazz.getConstructor(KafkaPublisherTelemetryFactory.class, KafkaPublisherTelemetryConfig.class, Properties.class, compileResult.loadClass("$TestProducer_TopicConfig"), Serializer.class);
    }

    @Test
    public void kafkaPublisherWithAop() throws Exception {
        compile(List.of(new KafkaPublisherAnnotationProcessor(), new AopAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @io.koraframework.logging.common.annotation.Log
              @Topic("test.sendTopic")
              void send(Long key, String value);
            }
            """);
    }

    @Test
    public void kafkaPublisherWithAopAndDefaultMethod() {
        compile(List.of(new KafkaPublisherAnnotationProcessor(), new AopAnnotationProcessor()), """
            @KafkaPublisher("test")
            public interface TestProducer {
              @io.koraframework.logging.common.annotation.Log
              @Topic("test.sendTopic")
              void send(String value);
              default void sendTwice(String value) {
                send(value);
                send(value);
              }
            }
            """);
        this.compileResult.assertSuccess();
    }
}
