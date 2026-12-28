package io.koraframework.kafka.common.containers;

import io.koraframework.common.Either;
import io.koraframework.kafka.common.consumer.$KafkaListenerConfig_ConfigValueMapper;
import io.koraframework.kafka.common.consumer.GeneratedListener;
import io.koraframework.kafka.common.consumer.KafkaListenerConfig;
import io.koraframework.kafka.common.consumer.containers.KafkaAssignConsumerContainer;
import io.koraframework.kafka.common.consumer.containers.KafkaSubscribeConsumerContainer;
import io.koraframework.kafka.common.consumer.telemetry.$KafkaConsumerTelemetryConfig_ConfigValueMapper;
import io.koraframework.kafka.common.consumer.telemetry.$KafkaConsumerTelemetryConfig_KafkaConsumerLoggingConfig_ConfigValueMapper;
import io.koraframework.kafka.common.consumer.telemetry.$KafkaConsumerTelemetryConfig_KafkaConsumerMetricsConfig_ConfigValueMapper;
import io.koraframework.kafka.common.consumer.telemetry.$KafkaConsumerTelemetryConfig_KafkaConsumerTracingConfig_ConfigValueMapper;
import io.koraframework.kafka.common.consumer.telemetry.impl.NoopKafkaConsumerTelemetry;
import io.koraframework.test.kafka.KafkaParams;
import io.koraframework.test.kafka.KafkaTestContainer;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.IntegerDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@ExtendWith(KafkaTestContainer.class)
class KafkaConsumerContainerReleaseTest {

    KafkaParams params;

    @Test
    void subscribeContainerStopsThreadsWhenConsumersFinishDuringWakeup() throws Exception {
        var container = new KafkaSubscribeConsumerContainer<>("release-subscribe", "test", config(), new StringDeserializer(), new IntegerDeserializer(),
            (observation, records, consumer, commitAllowed) -> {}, new NoopKafkaConsumerTelemetry(), null);

        assertReleaseStopsThreads("release-subscribe", container, consumer -> container.launchPollLoop(consumer, "test", System.nanoTime(), () -> {}));
    }

    @Test
    void assignContainerStopsThreadsWhenConsumersFinishDuringWakeup() throws Exception {
        var container = new KafkaAssignConsumerContainer<>("release-assign", "test", config(), new StringDeserializer(), new IntegerDeserializer(),
            new NoopKafkaConsumerTelemetry(), (observation, records, consumer, commitAllowed) -> {});

        assertReleaseStopsThreads("release-assign", container, consumer -> container.launchPollLoop(consumer, "test", 0, System.nanoTime(), () -> {}));
    }

    private static void assertReleaseStopsThreads(String listenerConfig, GeneratedListener container, java.util.function.Consumer<Consumer<String, Integer>> pollLoop) throws Exception {
        container.init();
        var polling = new CountDownLatch(2);
        for (int i = 0; i < 2; i++) {
            var consumer = consumerFinishedDuringWakeup(polling);
            Thread.ofPlatform().daemon().start(() -> pollLoop.accept(consumer));
        }
        assertThat(polling.await(10, TimeUnit.SECONDS)).isTrue();

        assertThatCode(container::release).doesNotThrowAnyException();

        for (var thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().startsWith("kafka-listener-" + listenerConfig)) {
                assertThat(thread.join(Duration.ofSeconds(10))).isTrue();
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Consumer<String, Integer> consumerFinishedDuringWakeup(CountDownLatch polling) {
        var woken = new CountDownLatch(1);
        var pollThread = new AtomicReference<Thread>();
        Consumer<String, Integer> consumer = Mockito.mock(Consumer.class);
        Mockito.when(consumer.poll(Mockito.any())).thenAnswer(_ -> {
            pollThread.set(Thread.currentThread());
            polling.countDown();
            woken.await();
            throw new WakeupException();
        });
        Mockito.doAnswer(_ -> {
            woken.countDown();
            pollThread.get().join(Duration.ofSeconds(10));
            return null;
        }).when(consumer).wakeup();
        return consumer;
    }

    private KafkaListenerConfig config() {
        var driverProps = new Properties();
        driverProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, params.bootstrapServers());
        driverProps.put(CommonClientConfigs.GROUP_ID_CONFIG, UUID.randomUUID().toString());
        return new $KafkaListenerConfig_ConfigValueMapper.KafkaListenerConfig_Impl(
            driverProps,
            List.of(params.createTopic("test-topic", 3)),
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
    }
}
