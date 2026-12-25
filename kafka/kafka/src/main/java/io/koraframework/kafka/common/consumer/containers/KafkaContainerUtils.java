package io.koraframework.kafka.common.consumer.containers;

import org.slf4j.Logger;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

final class KafkaContainerUtils {

    private KafkaContainerUtils() {}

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

    static boolean shutdownExecutorService(Logger logger, String listenerConfig, ExecutorService executorService, Duration shutdownAwait) {
        if (executorService.isTerminated()) {
            return true;
        }
        executorService.shutdown();
        try {
            logger.atDebug()
                .addKeyValue("listenerName", listenerConfig)
                .log("KafkaListener awaiting graceful shutdown...");
            var terminated = executorService.awaitTermination(shutdownAwait.toMillis(), TimeUnit.MILLISECONDS);
            if (!terminated) {
                executorService.shutdownNow();
            }
            return terminated;
        } catch (InterruptedException e) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
            return false;
        }
    }

    static class NamedThreadFactory implements ThreadFactory {

        private static final String CONSUMER_PREFIX = "kafka-listener-";

        private final AtomicInteger threadNumber = new AtomicInteger(1);
        private final String namePrefix;

        NamedThreadFactory(String prefix) {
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
