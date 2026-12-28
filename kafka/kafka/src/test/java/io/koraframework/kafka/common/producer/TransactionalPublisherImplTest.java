package io.koraframework.kafka.common.producer;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerGroupMetadata;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import io.koraframework.kafka.common.producer.telemetry.*;
import io.koraframework.kafka.common.producer.telemetry.impl.DefaultKafkaPublisherTelemetryFactory;
import io.koraframework.kafka.common.producer.telemetry.impl.NoopKafkaPublisherTelemetry;
import io.koraframework.test.kafka.KafkaParams;
import io.koraframework.test.kafka.KafkaTestContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.apache.kafka.clients.producer.ProducerConfig.TRANSACTIONAL_ID_CONFIG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(KafkaTestContainer.class)
class TransactionalPublisherImplTest {
    KafkaParams params;

    private static class CustomKafkaProducer implements GeneratedPublisher {
        private final Producer<byte[], byte[]> producer;

        private CustomKafkaProducer(Producer<byte[], byte[]> producer) {
            this.producer = producer;
        }

        @Override
        public void init() {

        }

        @Override
        public void release() {
            this.producer.close();
        }

        @Override
        public Producer<byte[], byte[]> producer() {
            return producer;
        }

        @Override
        public KafkaPublisherTelemetry telemetry() {
            return NoopKafkaPublisherTelemetry.INSTANCE;
        }
    }

    private static class DriverMetricsPublisher extends AbstractPublisher {
        private DriverMetricsPublisher(Properties driverProperties, KafkaPublisherTelemetryConfig telemetryConfig, KafkaPublisherTelemetry telemetry) {
            super("test", "test", driverProperties, telemetryConfig, telemetry);
        }
    }

    @Test
    void testCommitted() throws Exception {
        var readCommittedProps = new Properties();
        readCommittedProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        readCommittedProps.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
        readCommittedProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var readUncommittedProps = new Properties();
        readUncommittedProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        readUncommittedProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        readUncommittedProps.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_uncommitted");

        var producerProps = new Properties();
        producerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());

        var producerConfig = new $KafkaPublisherConfig_ConfigValueMapper.KafkaPublisherConfig_Impl(producerProps, new $KafkaPublisherTelemetryConfig_ConfigValueMapper.KafkaPublisherTelemetryConfig_Impl(
            new $KafkaPublisherTelemetryConfig_KafkaProducerLoggingConfig_ConfigValueMapper.KafkaProducerLoggingConfig_Defaults(),
            new $KafkaPublisherTelemetryConfig_KafkaProducerMetricsConfig_ConfigValueMapper.KafkaProducerMetricsConfig_Defaults(),
            new $KafkaPublisherTelemetryConfig_KafkaProducerTracingConfig_ConfigValueMapper.KafkaProducerTracingConfig_Defaults()
        ));
        var transactionalConfig = new $KafkaPublisherConfig_TransactionConfig_ConfigValueMapper.TransactionConfig_Impl(
            "test-", 5, Duration.ofSeconds(5)
        );

        producerConfig.driverProperties().put(TRANSACTIONAL_ID_CONFIG, transactionalConfig.idPrefix() + "-" + UUID.randomUUID());

        var testTopic = params.createTopic("test-topic", 3);
        var p = new TransactionalPublisherImpl<>(
            transactionalConfig,
            () -> new CustomKafkaProducer(new KafkaProducer<>(producerConfig.driverProperties(), new ByteArraySerializer(), new ByteArraySerializer()))
        );

        var key = "key".getBytes(StandardCharsets.UTF_8);
        var topicPartitions = List.of(
            new TopicPartition(testTopic, 0),
            new TopicPartition(testTopic, 1),
            new TopicPartition(testTopic, 2)
        );
        try (var committed = new KafkaConsumer<>(readCommittedProps, new ByteArrayDeserializer(), new ByteArrayDeserializer());
             var uncommitted = new KafkaConsumer<>(readUncommittedProps, new ByteArrayDeserializer(), new ByteArrayDeserializer())) {
            committed.assign(topicPartitions);
            uncommitted.assign(topicPartitions);
            committed.poll(Duration.ofMillis(100));
            uncommitted.poll(Duration.ofMillis(100));
            p.init();
            p.inTx(pub -> {
                pub.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
                pub.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
                pub.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
            });

            uncommitted.seekToBeginning(topicPartitions);
            committed.seekToBeginning(topicPartitions);
            assertThat(uncommitted.poll(Duration.ofSeconds(1))).hasSize(3);
            assertThat(committed.poll(Duration.ofSeconds(1))).hasSize(3);
        } finally {
            p.release();
        }
    }

    @Test
    void testAbort() throws Exception {
        var readCommittedProps = new Properties();
        readCommittedProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        readCommittedProps.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
        readCommittedProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var readUncommittedProps = new Properties();
        readUncommittedProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        readUncommittedProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        readUncommittedProps.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_uncommitted");

        var producerProps = new Properties();
        producerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());

        var producerConfig = new $KafkaPublisherConfig_ConfigValueMapper.KafkaPublisherConfig_Impl(producerProps, new $KafkaPublisherTelemetryConfig_ConfigValueMapper.KafkaPublisherTelemetryConfig_Impl(
            new $KafkaPublisherTelemetryConfig_KafkaProducerLoggingConfig_ConfigValueMapper.KafkaProducerLoggingConfig_Defaults(),
            new $KafkaPublisherTelemetryConfig_KafkaProducerMetricsConfig_ConfigValueMapper.KafkaProducerMetricsConfig_Defaults(),
            new $KafkaPublisherTelemetryConfig_KafkaProducerTracingConfig_ConfigValueMapper.KafkaProducerTracingConfig_Defaults()
        ));
        var transactionalConfig = new $KafkaPublisherConfig_TransactionConfig_ConfigValueMapper.TransactionConfig_Impl(
            "test-", 5, Duration.ofSeconds(5)
        );

        producerConfig.driverProperties().put(TRANSACTIONAL_ID_CONFIG, transactionalConfig.idPrefix() + "-" + UUID.randomUUID());

        var testTopic = params.createTopic("test-topic", 3);
        var p = new TransactionalPublisherImpl<>(
            transactionalConfig,
            () -> new CustomKafkaProducer(new KafkaProducer<>(producerConfig.driverProperties(), new ByteArraySerializer(), new ByteArraySerializer()))
        );

        var key = "key".getBytes(StandardCharsets.UTF_8);
        var topicPartitions = List.of(
            new TopicPartition(testTopic, 0),
            new TopicPartition(testTopic, 1),
            new TopicPartition(testTopic, 2)
        );
        try (var committed = new KafkaConsumer<>(readCommittedProps, new ByteArrayDeserializer(), new ByteArrayDeserializer());
             var uncommitted = new KafkaConsumer<>(readUncommittedProps, new ByteArrayDeserializer(), new ByteArrayDeserializer())) {
            committed.assign(topicPartitions);
            uncommitted.assign(topicPartitions);
            committed.poll(Duration.ofMillis(100));
            uncommitted.poll(Duration.ofMillis(100));
            p.init();
            p.withTx((tx) -> {
                var pub = tx.publisher();
                pub.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
                pub.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
                pub.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
                tx.sendOffsetsToTransaction(Map.of(), new ConsumerGroupMetadata("test"));
                tx.flush();

                committed.seekToBeginning(topicPartitions);
                uncommitted.seekToBeginning(topicPartitions);
                assertThat(uncommitted.poll(Duration.ofSeconds(1))).hasSize(3);
                assertThat(committed.poll(Duration.ofSeconds(1))).hasSize(0);

                tx.abort();
            });

            uncommitted.seekToBeginning(topicPartitions);
            committed.seekToBeginning(topicPartitions);
            assertThat(uncommitted.poll(Duration.ofSeconds(1))).hasSize(3);
            assertThat(committed.poll(Duration.ofSeconds(1))).hasSize(0);

            try (var tx = p.begin()) {
                tx.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
                tx.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
                tx.producer().send(params.producerRecord(testTopic, key, "value1".getBytes(StandardCharsets.UTF_8))).get();
            }
            uncommitted.seekToBeginning(topicPartitions);
            committed.seekToBeginning(topicPartitions);
            assertThat(uncommitted.poll(Duration.ofSeconds(1))).hasSize(6);
            assertThat(committed.poll(Duration.ofSeconds(1))).hasSize(3);
        } finally {
            p.release();
        }
    }

    private static <P extends GeneratedPublisher> TransactionalPublisher.Transaction<P> beginWhenSlotIsFree(TransactionalPublisherImpl<P> publisher) {
        for (int attempt = 1; ; attempt++) {
            try {
                return publisher.begin();
            } catch (TimeoutException e) {
                if (attempt == 50) {
                    throw e;
                }
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void testPoolRecoversAfterInitTransactionsFailure() throws Exception {
        var brokerDown = new AtomicBoolean(true);
        var failedProducers = new ArrayList<Producer<byte[], byte[]>>();
        var transactionalConfig = new $KafkaPublisherConfig_TransactionConfig_ConfigValueMapper.TransactionConfig_Impl(
            "test-", 2, Duration.ofMillis(200)
        );
        var p = new TransactionalPublisherImpl<>(transactionalConfig, () -> {
            Producer<byte[], byte[]> producer = Mockito.mock(Producer.class);
            if (brokerDown.get()) {
                Mockito.doThrow(new KafkaException("broker unavailable")).when(producer).initTransactions();
                failedProducers.add(producer);
            }
            return new CustomKafkaProducer(producer);
        });

        assertThatThrownBy(p::begin).isInstanceOf(KafkaException.class);
        assertThatThrownBy(p::begin).isInstanceOf(KafkaException.class);

        brokerDown.set(false);
        try (var tx = beginWhenSlotIsFree(p)) {
            assertThat(tx.producer()).isNotNull();
        }
        assertThat(failedProducers).hasSize(2);
        for (var failed : failedProducers) {
            Mockito.verify(failed, Mockito.timeout(10_000)).close();
        }
        p.release();
    }

    @Test
    @Timeout(30)
    @SuppressWarnings("unchecked")
    void testBeginDoesNotWaitForFailedProducerToClose() throws Exception {
        var brokerResponds = new CountDownLatch(1);
        Producer<byte[], byte[]> failed = Mockito.mock(Producer.class);
        Mockito.doThrow(new KafkaException("broker unavailable")).when(failed).initTransactions();
        Mockito.doAnswer(i -> {
            brokerResponds.await();
            return null;
        }).when(failed).close();
        Producer<byte[], byte[]> healthy = Mockito.mock(Producer.class);
        var producers = new ArrayDeque<>(List.of(failed, healthy));
        var transactionalConfig = new $KafkaPublisherConfig_TransactionConfig_ConfigValueMapper.TransactionConfig_Impl(
            "test-", 1, Duration.ofMillis(200)
        );
        var p = new TransactionalPublisherImpl<>(transactionalConfig, () -> new CustomKafkaProducer(producers.remove()));
        try {
            assertThatThrownBy(p::begin).isInstanceOf(KafkaException.class).hasMessage("broker unavailable");
            assertThatThrownBy(p::begin).isInstanceOf(TimeoutException.class).hasMessageStartingWith("Pooled producer was not available");
            brokerResponds.countDown();
            try (var tx = beginWhenSlotIsFree(p)) {
                assertThat(tx.producer()).isSameAs(healthy);
            }
        } finally {
            brokerResponds.countDown();
            p.release();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void testCloseProducerWhenBeginTransactionFailsOnNewProducer() throws Exception {
        Producer<byte[], byte[]> producer = Mockito.mock(Producer.class);
        Mockito.doThrow(new KafkaException("fenced")).when(producer).beginTransaction();
        var transactionalConfig = new $KafkaPublisherConfig_TransactionConfig_ConfigValueMapper.TransactionConfig_Impl(
            "test-", 1, Duration.ofMillis(200)
        );
        var p = new TransactionalPublisherImpl<>(transactionalConfig, () -> new CustomKafkaProducer(producer));

        assertThatThrownBy(p::begin).isInstanceOf(KafkaException.class).hasMessage("fenced");
        Mockito.verify(producer).close();
        p.release();
    }

    @Test
    @SuppressWarnings("unchecked")
    void testCallbackExceptionIsRethrownWhenCallbackAlreadyAborted() throws Exception {
        Producer<byte[], byte[]> producer = Mockito.mock(Producer.class);
        var transactionalConfig = new $KafkaPublisherConfig_TransactionConfig_ConfigValueMapper.TransactionConfig_Impl(
            "test-", 1, Duration.ofMillis(200)
        );
        var p = new TransactionalPublisherImpl<>(transactionalConfig, () -> new CustomKafkaProducer(producer));
        var error = new IllegalArgumentException("invalid order");

        assertThatThrownBy(() -> p.withTx(tx -> {
            tx.abort();
            if (tx.producer() != null) {
                throw error;
            }
        })).isSameAs(error);
        Mockito.verify(producer).abortTransaction();
        p.release();
    }

    @Test
    void testFencedProducerIsReleasedWithItsDriverMetrics() throws Exception {
        var registry = new SimpleMeterRegistry();
        var telemetryConfig = new $KafkaPublisherTelemetryConfig_ConfigValueMapper.KafkaPublisherTelemetryConfig_Impl(
            new $KafkaPublisherTelemetryConfig_KafkaProducerLoggingConfig_ConfigValueMapper.KafkaProducerLoggingConfig_Defaults(),
            new $KafkaPublisherTelemetryConfig_KafkaProducerMetricsConfig_ConfigValueMapper.KafkaProducerMetricsConfig_Impl(true, true, new Duration[0], Map.of()),
            new $KafkaPublisherTelemetryConfig_KafkaProducerTracingConfig_ConfigValueMapper.KafkaProducerTracingConfig_Defaults()
        );
        var telemetryFactory = new DefaultKafkaPublisherTelemetryFactory(null, registry, null, null);
        var driverProperties = new Properties();
        driverProperties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        driverProperties.put(TRANSACTIONAL_ID_CONFIG, UUID.randomUUID().toString());
        var transactionalConfig = new $KafkaPublisherConfig_TransactionConfig_ConfigValueMapper.TransactionConfig_Impl(
            "test-", 1, Duration.ofSeconds(5)
        );
        var testTopic = params.createTopic("test-topic", 1);
        var p = new TransactionalPublisherImpl<>(transactionalConfig, () -> new DriverMetricsPublisher(driverProperties, telemetryConfig,
            telemetryFactory.get("test", "test", telemetryConfig, driverProperties)));

        assertThatThrownBy(() -> p.inTx(pub -> {
            assertThat(registry.getMeters()).isNotEmpty();
            pub.producer().send(new ProducerRecord<>(testTopic, "value1".getBytes(StandardCharsets.UTF_8))).get();
            try (var fencing = new KafkaProducer<>(driverProperties, new ByteArraySerializer(), new ByteArraySerializer())) {
                fencing.initTransactions();
            }
        })).isInstanceOf(KafkaException.class);

        assertThat(registry.getMeters()).isEmpty();
        p.release();
    }

    @Test
    void testPoolRecoversWhenCallbackFinishesTransactionItself() throws Exception {
        var driverProperties = new Properties();
        driverProperties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        driverProperties.put(TRANSACTIONAL_ID_CONFIG, UUID.randomUUID().toString());
        var transactionalConfig = new $KafkaPublisherConfig_TransactionConfig_ConfigValueMapper.TransactionConfig_Impl(
            "test-", 1, Duration.ofMillis(200)
        );
        var p = new TransactionalPublisherImpl<>(transactionalConfig,
            () -> new CustomKafkaProducer(new KafkaProducer<>(driverProperties, new ByteArraySerializer(), new ByteArraySerializer())));
        try {
            assertThatThrownBy(() -> p.withTx(tx -> {
                tx.producer().commitTransaction();
            })).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> p.withTx(tx -> {
                tx.producer().abortTransaction();
                tx.abort();
            })).isInstanceOf(IllegalStateException.class);
            try (var tx = p.begin()) {
                assertThat(tx.producer()).isNotNull();
            }
        } finally {
            p.release();
        }
    }
}
