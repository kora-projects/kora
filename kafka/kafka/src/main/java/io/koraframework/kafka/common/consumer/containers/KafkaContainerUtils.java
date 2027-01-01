package io.koraframework.kafka.common.consumer.containers;

import io.koraframework.common.util.TimeUtils;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

final class KafkaContainerUtils {

    private KafkaContainerUtils() {}

    static <K, V> ConsumerRecords<K, V> firstPoll(Logger logger, String listenerConfig, String listenerLogName, Consumer<K, V> consumer, long started) {
        var records = consumer.poll(Duration.ofMillis(10));
        logger.atInfo()
            .addKeyValue("listenerName", listenerConfig)
            .log("{} first poll for '{}' records in {}",
                listenerLogName, records.count(), TimeUtils.tookForLogging(started));
        return records;
    }

    static void backOff(Logger logger, String listenerConfig, String listenerLogName, AtomicLong backoffTimeout) {
        try {
            logger.atDebug()
                .addKeyValue("listenerName", listenerConfig)
                .log("{} backing off for {}ms...", listenerLogName, backoffTimeout.get());
            Thread.sleep(backoffTimeout.get());
        } catch (InterruptedException e) {
            logger.atError()
                .addKeyValue("listenerName", listenerConfig)
                .log("{} error interrupting thread", listenerLogName, e);
        }
        if (backoffTimeout.get() < 60000) {
            backoffTimeout.set(backoffTimeout.get() * 2);
        }
    }

    static void awaitInitialization(CountDownLatch initLatch, String listenerConfig, @Nullable Duration timeout) {
        if (timeout != null) {
            try {
                if (!initLatch.await(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    throw new RuntimeException("KafkaListener '{}' failed to start, due to timeout in {}ms".formatted(
                        listenerConfig, TimeUtils.durationForLogging(timeout)));
                }
            } catch (InterruptedException ignore) {
            }
        }
    }

    public static class NamedThreadFactory implements ThreadFactory {

        private static final String CONSUMER_PREFIX = "kafka-listener-";

        private final AtomicInteger threadNumber = new AtomicInteger(1);
        private final String namePrefix;

        public NamedThreadFactory(String prefix) {
            namePrefix = prefix;
        }

        public Thread newThread(Runnable runnable) {
            var thread = new Thread(runnable, CONSUMER_PREFIX + namePrefix + threadNumber.getAndIncrement());
            thread.setDaemon(false);
            thread.setPriority(Thread.NORM_PRIORITY);
            return thread;
        }
    }
}
