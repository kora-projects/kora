package io.koraframework.application.graph;

import io.koraframework.application.graph.internal.AotTraining;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

public final class KoraApplication {

    /**
     * AOT cache training run (-XX:AOTCacheOutput): the graph keeps initializing when a component fails and the
     * application exits right after init, the JVM writes the cache on exit.
     */
    private static final boolean AOT_TRAINING = AotTraining.enabled();

    private KoraApplication() {
        throw new IllegalStateException("KoraApplication is a utility class and cannot be instantiated");
    }

    /**
     * A component of a training run may never have connected, its release must not hold the JVM from writing the cache.
     */
    private static void releaseWithDeadline(InitializedGraph graph, Logger logger) throws Exception {
        var timeout = AotTraining.stageTimeout().toMillis();
        var release = new CompletableFuture<@Nullable Void>();
        Thread.ofVirtual().name("kora-release").start(() -> {
            try {
                graph.release();
                release.complete(null);
            } catch (Throwable t) {
                release.completeExceptionally(t);
            }
        });
        try {
            release.get(timeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            logger.warn("AOT training: release is not finished in {}ms, the application exits without waiting for it", timeout);
        } catch (ExecutionException e) {
            logger.warn("AOT training: release failed", e.getCause());
        }
    }

    public static void run(Supplier<ApplicationGraphDraw> supplier) {
        run(supplier, true);
    }

    public static void run(Supplier<ApplicationGraphDraw> supplier, boolean keepAlive) {
        var initStart = System.nanoTime();
        var graphDraw = supplier.get();
        var logger = LoggerFactory.getLogger(graphDraw.getRoot());
        logger.debug("Application initializing...");

        var keepAliveLock = new ReentrantLock();
        var condition = keepAliveLock.newCondition();
        InitializedGraph graph;
        try {
            graph = graphDraw.init();
            var initEnd = System.nanoTime();
            var initTook = Duration.ofNanos(initEnd - initStart).toMillis();
            try {
                var uptimeTook = ManagementFactory.getRuntimeMXBean().getUptime() / 1000.0;
                logger.info("Application initialized in {}ms (JVM running for {}s)", initTook, uptimeTook);
            } catch (Throwable ex) {
                logger.info("Application initialized in {}ms", initTook);
            }
        } catch (Throwable e) {
            logger.error("Application initializing failed with error", e);
            e.printStackTrace();
            try {
                Thread.sleep(100);// so async logger is able to write exception to log
            } catch (InterruptedException ignore) {}
            System.exit(-1);
            return;
        }

        var initializedGraph = graph;
        var thread = new Thread(() -> {
            // release runs inside the hook itself: the JVM only guarantees it waits for
            // registered shutdown hooks to finish, not for arbitrary other application threads,
            // so signalling the condition from here without releasing first would let the JVM
            // halt before release() has actually completed
            try {
                logger.info("Application shutdown...");
                var releaseStart = System.nanoTime();
                if (AOT_TRAINING) {
                    releaseWithDeadline(initializedGraph, logger);
                } else {
                    initializedGraph.release();
                }
                var releaseTook = Duration.ofNanos(System.nanoTime() - releaseStart).toMillis();
                logger.info("Application released in {}ms", releaseTook);
            } catch (Exception e) {
                // System.exit() from within a shutdown hook can deadlock the JVM, so just log here
                logger.error("Application release error", e);
            } finally {
                if (keepAlive) {
                    keepAliveLock.lock();
                    condition.signalAll();
                    keepAliveLock.unlock();
                }
            }
        });
        thread.setName("kora-shutdown");
        Runtime.getRuntime().addShutdownHook(thread);

        if (AOT_TRAINING) {
            logger.info("AOT training run is complete, the application exits");
            System.exit(0);
        }

        if (keepAlive) {
            keepAliveLock.lock();
            try {
                condition.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                keepAliveLock.unlock();
            }
        }
    }
}
