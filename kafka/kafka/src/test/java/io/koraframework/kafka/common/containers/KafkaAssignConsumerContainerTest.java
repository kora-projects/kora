package io.koraframework.kafka.common.containers;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import io.koraframework.kafka.common.consumer.KafkaListenerConfig;
import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerTelemetry;
import org.apache.kafka.clients.admin.NewPartitions;
import org.apache.kafka.clients.admin.RecordsToDelete;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.IntegerDeserializer;
import org.apache.kafka.common.serialization.IntegerSerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import io.koraframework.common.Either;
import io.koraframework.kafka.common.consumer.$KafkaListenerConfig_ConfigValueMapper;
import io.koraframework.kafka.common.consumer.containers.KafkaAssignConsumerContainer;
import io.koraframework.kafka.common.consumer.containers.handlers.impl.RecordHandler;
import io.koraframework.kafka.common.consumer.telemetry.impl.NoopKafkaConsumerPollObservation;
import io.koraframework.kafka.common.consumer.telemetry.impl.NoopKafkaConsumerTelemetry;
import org.jspecify.annotations.Nullable;
import io.koraframework.kafka.common.consumer.telemetry.*;
import io.koraframework.test.kafka.KafkaParams;
import io.koraframework.test.kafka.KafkaTestContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(KafkaTestContainer.class)
class KafkaAssignConsumerContainerTest {
    static {
        if (LoggerFactory.getLogger("org.apache.kafka") instanceof Logger log) {
            log.setLevel(Level.OFF);
        }
    }

    KafkaParams params;

    @Test
    void test() throws InterruptedException {
        var driverProps = new Properties();
        driverProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        driverProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var testTopic = params.createTopic("test-topic", 3);
        var config = new $KafkaListenerConfig_ConfigValueMapper.KafkaListenerConfig_Impl(
            driverProps,
            List.of(testTopic),
            null,
            null,
            Either.right(KafkaListenerConfig.Offset.earliest),
            Duration.ofMillis(100),
            Duration.ofMillis(100),
            Integer.valueOf(2),
            Duration.ofSeconds(1),
            Duration.ofMillis(10000),
            true,
            null,
            new $KafkaConsumerTelemetryConfig_ConfigValueMapper.KafkaConsumerTelemetryConfig_Impl(
                new $KafkaConsumerTelemetryConfig_KafkaConsumerLoggingConfig_ConfigValueMapper.KafkaConsumerLoggingConfig_Defaults(),
                new $KafkaConsumerTelemetryConfig_KafkaConsumerMetricsConfig_ConfigValueMapper.KafkaConsumerMetricsConfig_Defaults(),
                new $KafkaConsumerTelemetryConfig_KafkaConsumerTracingConfig_ConfigValueMapper.KafkaConsumerTracingConfig_Defaults()
            )
        );
        var deque = new ConcurrentLinkedDeque<>();
        var telemetry = Mockito.mock(KafkaConsumerTelemetry.class);
        var container = new KafkaAssignConsumerContainer<>("test", "test", config, new StringDeserializer(), new IntegerDeserializer(), telemetry, (observation, records, consumer, commitAllowed) -> {
            for (var record : records) {
                try {
                    deque.offer(record);
                } catch (Exception e) {
                    deque.offer(e);
                }
            }
        });
        try {
            container.init();
            params.withProducer(new IntegerSerializer(), producer -> {
                var latch = new CountDownLatch(100);
                for (int i = 0; i < 100; i++) {
                    var record = new ProducerRecord<>(params.topic("test-topic"), i % 3, String.valueOf(i), i);
                    producer.send(record, (metadata, exception) -> latch.countDown());
                }
                try {
                    latch.await();
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            });
            Thread.sleep(2000);

            assertThat(deque.size()).isEqualTo(100);
            deque.clear();

            params.withAdmin(admin -> {
                try {
                    admin.createPartitions(Map.of(params.topic("test-topic"), NewPartitions.increaseTo(5))).all().get();
                } catch (InterruptedException | ExecutionException e) {
                    throw new RuntimeException(e);
                }
            });
            Thread.sleep(1000);

            params.withProducer(new IntegerSerializer(), producer -> {
                var latch = new CountDownLatch(100);
                for (int i = 0; i < 100; i++) {
                    var record = new ProducerRecord<>(params.topic("test-topic"), i % 5, String.valueOf(i), i);
                    producer.send(record, (metadata, exception) -> {
                        if (exception != null) {
                            exception.printStackTrace();
                        }
                        latch.countDown();
                    });
                }
                try {
                    latch.await();
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            });
            Thread.sleep(2000);
            assertThat(deque.size()).isEqualTo(100);
        } finally {
            container.release();
        }
    }

    @Test
    void restartAfterFailedFirstBatchContinuesFromWhereReadingStarted() throws InterruptedException {
        var testTopic = params.createTopic("retry-topic", 2);
        var config = config(params.bootstrapServers(), testTopic, Either.right(KafkaListenerConfig.Offset.latest), Duration.ofSeconds(30));
        var handled = new LinkedBlockingQueue<String>();
        var failed = new AtomicBoolean();
        var handler = new RecordHandler<String, String>(false, () -> (consumer, observation, record) -> {
            handled.add(record.value());
            if (failed.compareAndSet(false, true)) {
                params.send("retry-topic", 1, "k", "sent-to-quiet-partition");
                throw new IllegalStateException("transient error");
            }
        });
        var container = new KafkaAssignConsumerContainer<>("test", "test", config, new StringDeserializer(), new StringDeserializer(), NoopKafkaConsumerTelemetry.INSTANCE, handler);
        try {
            container.init();
            String failedRecord = null;
            for (int i = 0; i < 100 && failedRecord == null; i++) {
                params.send("retry-topic", 0, "k", "v" + i);
                failedRecord = handled.poll(200, TimeUnit.MILLISECONDS);
            }
            assertThat(failedRecord).isNotNull();

            var expected = new HashSet<>(Set.of(failedRecord, "sent-to-quiet-partition"));
            while (!expected.isEmpty()) {
                var record = handled.poll(10, TimeUnit.SECONDS);
                assertThat(record).as("records %s must be delivered after restart", expected).isNotNull();
                expected.remove(record);
            }
        } finally {
            container.release();
        }
    }

    static List<Either<Duration, KafkaListenerConfig.Offset>> offsetsBeforeBacklog() {
        return List.of(Either.right(KafkaListenerConfig.Offset.earliest), Either.left(Duration.ofMinutes(5)));
    }

    @ParameterizedTest
    @MethodSource("offsetsBeforeBacklog")
    void backlogIsReadWhenRetentionRemovesItsStartBeforeRestart(Either<Duration, KafkaListenerConfig.Offset> offset) throws InterruptedException {
        var testTopic = params.createTopic("retention-topic", 1);
        for (int i = 0; i < 4; i++) {
            params.send("retention-topic", 0, "k", "v" + i);
        }
        var config = config(params.bootstrapServers(), testTopic, offset, Duration.ofSeconds(30));
        var handled = new LinkedBlockingQueue<String>();
        var failed = new AtomicBoolean();
        var handler = new RecordHandler<String, String>(false, () -> (consumer, observation, record) -> {
            handled.add(record.value());
            if (failed.compareAndSet(false, true)) {
                deleteRecordsBefore(testTopic, 2);
                throw new IllegalStateException("transient error");
            }
        });
        var container = new KafkaAssignConsumerContainer<>("test", "test", config, new StringDeserializer(), new StringDeserializer(), NoopKafkaConsumerTelemetry.INSTANCE, handler);
        try {
            container.init();
            for (var expected : List.of("v0", "v2", "v3")) {
                assertThat(handled.poll(20, TimeUnit.SECONDS)).isEqualTo(expected);
            }
        } finally {
            container.release();
        }
    }

    @Test
    void recordsOlderThanDurationOffsetAreReadAfterRestart() throws InterruptedException {
        var testTopic = params.createTopic("old-topic", 1);
        var config = config(params.bootstrapServers(), testTopic, Either.left(Duration.ofMinutes(5)), Duration.ofSeconds(30));
        var handled = new LinkedBlockingQueue<String>();
        var failed = new AtomicBoolean();
        var handler = new RecordHandler<String, String>(false, () -> (consumer, observation, record) -> {
            handled.add(record.value());
            if (failed.compareAndSet(false, true)) {
                sendHourOldRecord(testTopic, "v1");
                throw new IllegalStateException("transient error");
            }
        });
        var container = new KafkaAssignConsumerContainer<>("test", "test", config, new StringDeserializer(), new StringDeserializer(), NoopKafkaConsumerTelemetry.INSTANCE, handler);
        try {
            container.init();
            sendHourOldRecord(testTopic, "v0");
            for (var expected : List.of("v0", "v0", "v1")) {
                assertThat(handled.poll(20, TimeUnit.SECONDS)).isEqualTo(expected);
            }
        } finally {
            container.release();
        }
    }

    private void sendHourOldRecord(String topic, String value) {
        params.withProducer(new StringSerializer(), producer -> {
            try {
                producer.send(new ProducerRecord<>(topic, 0, System.currentTimeMillis() - Duration.ofHours(1).toMillis(), "k", value)).get();
            } catch (InterruptedException | ExecutionException e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void listenerWithoutDriverOffsetResetRecoversWhenItsStartIsRemoved() throws InterruptedException {
        var testTopic = params.createTopic("none-topic", 1);
        var config = config(params.bootstrapServers(), testTopic, Either.right(KafkaListenerConfig.Offset.latest), Duration.ofSeconds(30));
        config.driverProperties().put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "none");
        var handled = new LinkedBlockingQueue<String>();
        var failed = new AtomicBoolean();
        var handler = new RecordHandler<String, String>(false, () -> (consumer, observation, record) -> {
            if (failed.compareAndSet(false, true)) {
                deleteRecordsBefore(testTopic, record.offset() + 1);
                throw new IllegalStateException("transient error");
            }
            handled.add(record.value());
        });
        var container = new KafkaAssignConsumerContainer<>("test", "test", config, new StringDeserializer(), new StringDeserializer(), NoopKafkaConsumerTelemetry.INSTANCE, handler);
        try {
            container.init();
            String record = null;
            for (int i = 0; i < 100 && record == null; i++) {
                params.send("none-topic", 0, "k", "v" + i);
                record = handled.poll(200, TimeUnit.MILLISECONDS);
            }
            assertThat(record).isNotNull();
        } finally {
            container.release();
        }
    }

    @Test
    void handledBatchIsNotRepeatedWhenLagRefreshFails() throws InterruptedException {
        var testTopic = params.createTopic("lag-topic", 2);
        params.send("lag-topic", 0, "k", "p0");
        params.send("lag-topic", 1, "k", "p1");
        var config = config(params.bootstrapServers(), testTopic, Either.right(KafkaListenerConfig.Offset.earliest), Duration.ofSeconds(30));
        var lagFailed = new CountDownLatch(1);
        var telemetry = Mockito.mock(KafkaConsumerTelemetry.class);
        Mockito.when(telemetry.observePoll()).thenReturn(NoopKafkaConsumerPollObservation.INSTANCE);
        Mockito.doAnswer(i -> {
            if (lagFailed.getCount() > 0) {
                lagFailed.countDown();
                throw new IllegalStateException("lag refresh failed");
            }
            return null;
        }).when(telemetry).reportLag(Mockito.any(), Mockito.anyLong());
        var handled = new LinkedBlockingQueue<String>();
        var handler = new RecordHandler<String, String>(false, () -> (consumer, observation, record) -> handled.add(record.value()));
        var container = new KafkaAssignConsumerContainer<>("test", "test", config, new StringDeserializer(), new StringDeserializer(), telemetry, handler);
        try {
            container.init();
            assertThat(lagFailed.await(20, TimeUnit.SECONDS)).isTrue();
            params.send("lag-topic", 0, "k", "last-p0");
            params.send("lag-topic", 1, "k", "last-p1");

            var all = new ArrayList<String>();
            while (!all.containsAll(List.of("last-p0", "last-p1"))) {
                var record = handled.poll(20, TimeUnit.SECONDS);
                assertThat(record).isNotNull();
                all.add(record);
            }
            assertThat(all).containsExactlyInAnyOrder("p0", "p1", "last-p0", "last-p1");
        } finally {
            container.release();
        }
    }

    private void deleteRecordsBefore(String topic, long offset) {
        params.withAdmin(admin -> {
            try {
                admin.deleteRecords(Map.of(new TopicPartition(topic, 0), RecordsToDelete.beforeOffset(offset))).all().get();
            } catch (InterruptedException | ExecutionException e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void durationOffsetStartsOnEmptyPartition() throws InterruptedException {
        var testTopic = params.createTopic("empty-topic", 1);
        var config = config(params.bootstrapServers(), testTopic, Either.left(Duration.ofMinutes(5)), Duration.ofSeconds(15));
        var queue = new LinkedBlockingQueue<String>();
        var container = new KafkaAssignConsumerContainer<String, String>("test", "test", config, new StringDeserializer(), new StringDeserializer(), NoopKafkaConsumerTelemetry.INSTANCE,
            (observation, records, consumer, commitAllowed) -> records.forEach(r -> queue.add(r.value())));
        try {
            container.init();
            params.send("empty-topic", 0, "k", "v1");
            assertThat(queue.poll(20, TimeUnit.SECONDS)).isEqualTo("v1");
        } finally {
            container.release();
        }
    }

    @Test
    void initializationFailTimeoutMessageNamesListener() {
        var testTopic = params.createTopic("init-topic", 1);
        var config = config(params.bootstrapServers(), testTopic, Either.right(KafkaListenerConfig.Offset.latest), Duration.ofMillis(1));
        var container = new KafkaAssignConsumerContainer<String, String>("kafka.ordersConsumer", "test", config, new StringDeserializer(), new StringDeserializer(), NoopKafkaConsumerTelemetry.INSTANCE,
            (observation, records, consumer, commitAllowed) -> {});
        try {
            assertThatThrownBy(container::init).hasMessage("KafkaListener 'kafka.ordersConsumer' failed to start, due to timeout in 0.001s");
        } finally {
            container.release();
        }
    }

    private static KafkaListenerConfig config(String bootstrapServers, String topic, Either<Duration, KafkaListenerConfig.Offset> offset, @Nullable Duration initializationFailTimeout) {
        var driverProps = new Properties();
        driverProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        return new $KafkaListenerConfig_ConfigValueMapper.KafkaListenerConfig_Impl(
            driverProps,
            List.of(topic),
            null,
            null,
            offset,
            Duration.ofMillis(100),
            Duration.ofMillis(100),
            Integer.valueOf(1),
            Duration.ofSeconds(1),
            Duration.ofMillis(10000),
            true,
            initializationFailTimeout,
            new $KafkaConsumerTelemetryConfig_ConfigValueMapper.KafkaConsumerTelemetryConfig_Impl(
                new $KafkaConsumerTelemetryConfig_KafkaConsumerLoggingConfig_ConfigValueMapper.KafkaConsumerLoggingConfig_Defaults(),
                new $KafkaConsumerTelemetryConfig_KafkaConsumerMetricsConfig_ConfigValueMapper.KafkaConsumerMetricsConfig_Defaults(),
                new $KafkaConsumerTelemetryConfig_KafkaConsumerTracingConfig_ConfigValueMapper.KafkaConsumerTracingConfig_Defaults()
            )
        );
    }
}
