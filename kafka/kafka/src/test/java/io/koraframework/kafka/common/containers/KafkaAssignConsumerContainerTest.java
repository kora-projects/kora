package io.koraframework.kafka.common.containers;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import io.koraframework.kafka.common.consumer.KafkaListenerConfig;
import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerTelemetry;
import org.apache.kafka.clients.admin.NewPartitions;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.IntegerDeserializer;
import org.apache.kafka.common.serialization.IntegerSerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import io.koraframework.common.Either;
import io.koraframework.kafka.common.consumer.$KafkaListenerConfig_ConfigValueMapper;
import io.koraframework.kafka.common.consumer.containers.KafkaAssignConsumerContainer;
import io.koraframework.kafka.common.consumer.telemetry.*;
import io.koraframework.test.kafka.KafkaParams;
import io.koraframework.test.kafka.KafkaTestContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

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
        var testTopic = params.createTopic("test-topic", 3);
        var values = new LinkedBlockingQueue<Integer>();
        var container = container(testTopic, null, values);
        try {
            container.init();
            sendRange(3);
            assertReceivedRange(values);

            params.withAdmin(admin -> {
                try {
                    admin.createPartitions(Map.of(params.topic("test-topic"), NewPartitions.increaseTo(5))).all().get();
                } catch (InterruptedException | ExecutionException e) {
                    throw new RuntimeException(e);
                }
            });

            sendRange(5);
            assertReceivedRange(values);
        } finally {
            container.release();
        }
        assertThat(values).isEmpty();
    }

    @Test
    void initTimeoutMessageNamesListenerAndTimeout() {
        var testTopic = params.createTopic("test-topic", 1);
        var container = container(testTopic, Duration.ZERO, new LinkedBlockingQueue<>());
        try {
            assertThatThrownBy(container::init).hasMessage("KafkaListener 'test' failed to start, due to timeout in 0s");
        } finally {
            container.release();
        }
    }

    @Test
    void initAndReleaseKeepInterruptStatus() {
        var testTopic = params.createTopic("test-topic", 1);
        var container = container(testTopic, Duration.ofMinutes(1), new LinkedBlockingQueue<>());
        try {
            Thread.currentThread().interrupt();
            container.init();
            assertThat(Thread.interrupted()).isTrue();

            Thread.currentThread().interrupt();
        } finally {
            container.release();
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    private KafkaAssignConsumerContainer<String, Integer> container(String topic, Duration initializationFailTimeout, Queue<Integer> values) {
        var driverProps = new Properties();
        driverProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        driverProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var config = new $KafkaListenerConfig_ConfigValueMapper.KafkaListenerConfig_Impl(
            driverProps,
            List.of(topic),
            null,
            null,
            Either.right(KafkaListenerConfig.Offset.earliest),
            Duration.ofMillis(100),
            Duration.ofMillis(100),
            Integer.valueOf(2),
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
        var telemetry = Mockito.mock(KafkaConsumerTelemetry.class);
        return new KafkaAssignConsumerContainer<>("test", "test", config, new StringDeserializer(), new IntegerDeserializer(), telemetry, (observation, records, consumer, commitAllowed) -> {
            for (var record : records) {
                values.add(record.value());
            }
        });
    }

    private void sendRange(int partitions) {
        params.withProducer(new IntegerSerializer(), producer -> {
            try {
                for (int i = 0; i < 100; i++) {
                    producer.send(new ProducerRecord<>(params.topic("test-topic"), i % partitions, String.valueOf(i), i)).get();
                }
            } catch (InterruptedException | ExecutionException e) {
                throw new RuntimeException(e);
            }
        });
    }

    private static void assertReceivedRange(BlockingQueue<Integer> values) throws InterruptedException {
        var received = new ArrayList<Integer>();
        for (int i = 0; i < 100; i++) {
            received.add(values.poll(30, TimeUnit.SECONDS));
        }
        assertThat(received).containsExactlyInAnyOrderElementsOf(IntStream.range(0, 100).boxed().toList());
    }
}
