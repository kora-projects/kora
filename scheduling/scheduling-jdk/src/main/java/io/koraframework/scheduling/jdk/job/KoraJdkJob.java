package io.koraframework.scheduling.jdk.job;

import io.koraframework.application.graph.Lifecycle;
import io.koraframework.common.telemetry.Observation;
import io.koraframework.common.telemetry.OpentelemetryContext;
import io.koraframework.common.util.TimeUtils;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.koraframework.scheduling.jdk.SchedulingJdkExecutor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public abstract class KoraJdkJob implements Lifecycle {

    private final Logger logger;

    private final ReentrantLock lock = new ReentrantLock(true);
    private final ReentrantLock executionLock = new ReentrantLock(true);

    private final SchedulingTelemetry telemetry;
    private final SchedulingJdkExecutor service;
    private final Runnable command;
    private final boolean enabled;

    private volatile boolean started = false;
    private volatile @Nullable ScheduledFuture<?> scheduledFuture;
    private volatile @Nullable Thread executionThread;
    private long generation;

    public KoraJdkJob(SchedulingTelemetry telemetry, SchedulingJdkExecutor service, Runnable command) {
        this(telemetry, service, command, true);
    }

    /**
     * @param enabled {@code false} when the job is disabled by the {@code enabled} key of its configuration and is never scheduled
     */
    public KoraJdkJob(SchedulingTelemetry telemetry, SchedulingJdkExecutor service, Runnable command, boolean enabled) {
        this.logger = LoggerFactory.getLogger(telemetry.jobClass());
        this.telemetry = telemetry;
        this.service = service;
        this.command = command;
        this.enabled = enabled;
    }

    /**
     * Schedules an execution, or returns {@code null} if no future execution exists.
     */
    protected abstract @Nullable ScheduledFuture<?> schedule(SchedulingJdkExecutor service, Runnable command);

    /**
     * Whether to schedule another execution after the current execution completes.
     * Executors handle repetition themselves for fixed-rate and fixed-delay jobs.
     */
    protected boolean rescheduleAfterRun() {
        return false;
    }

    // Called under lock so release() always cancels the latest scheduled execution.
    private void scheduleNext(long generation) {
        try {
            this.scheduledFuture = this.schedule(this.service, () -> this.runJob(generation));
        } catch (RuntimeException | Error e) {
            this.started = false;
            this.scheduledFuture = null;
            throw e;
        }
        if (this.scheduledFuture == null) {
            this.started = false;
            logger.warn("JDK Job '{}#{}' won't be scheduled because it has no next fire time",
                telemetry.jobClass().getCanonicalName(), telemetry.jobMethod());
        }
    }

    @Override
    public final void init() {
        if (!this.enabled) {
            logger.info("JDK Job '{}#{}' is disabled by configuration and won't be scheduled", telemetry.jobClass().getCanonicalName(), telemetry.jobMethod());
            return;
        }
        this.lock.lock();
        try {
            if (this.started) {
                return;
            }
            this.started = true;
            logger.debug("JDK Job '{}#{}' starting...", telemetry.jobClass().getCanonicalName(), telemetry.jobMethod());
            final long started = TimeUtils.started();

            this.scheduleNext(++this.generation);

            if (this.started) {
                logger.info("JDK Job '{}#{}' started in {}", telemetry.jobClass().getCanonicalName(), telemetry.jobMethod(),
                    TimeUtils.tookForLogging(started));
            }
        } finally {
            this.lock.unlock();
        }
    }

    private void runJob(long generation) {
        // Serialize executions across release/init without blocking lifecycle operations.
        try {
            this.executionLock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        this.executionThread = Thread.currentThread();
        try {
            this.lock.lock();
            try {
                if (!this.started || this.generation != generation) {
                    return;
                }
            } finally {
                this.lock.unlock();
            }
            ScopedValue.where(io.koraframework.logging.common.MDC.VALUE, new io.koraframework.logging.common.MDC())
                .where(OpentelemetryContext.VALUE, io.opentelemetry.context.Context.root())
                .run(() -> {
                    MDC.clear();
                    var observation = this.telemetry.observe();
                    ScopedValue.where(Observation.VALUE, observation)
                        .where(OpentelemetryContext.VALUE, io.opentelemetry.context.Context.root().with(observation.span()))
                        .run(() -> {
                            observation.observeRun();
                            try {
                                this.command.run();
                            } catch (Throwable e) {
                                observation.observeError(e);
                                // Not rethrown: that would cancel the repeating schedule, so nothing else would log it
                                if (!this.telemetry.isLoggingEnabled()) {
                                    logger.warn("JDK Job '{}#{}' execution failed",
                                        telemetry.jobClass().getCanonicalName(), telemetry.jobMethod(), e);
                                }
                            } finally {
                                observation.end();
                            }
                        });
                });
            this.lock.lock();
            try {
                if (this.started && this.generation == generation && this.rescheduleAfterRun()) {
                    this.scheduleNext(generation);
                }
            } finally {
                this.lock.unlock();
            }
        } finally {
            this.executionThread = null;
            this.executionLock.unlock();
        }
    }

    @Override
    public final void release() {
        logger.debug("JDK Job '{}#{}' stopping...", telemetry.jobClass().getCanonicalName(), telemetry.jobMethod());
        final long started = TimeUtils.started();

        this.lock.lock();
        try {
            if (!this.started) {
                return;
            }
            this.started = false;

            var f = this.scheduledFuture;
            this.scheduledFuture = null;
            if (f != null) {
                f.cancel(false);
            }
        } finally {
            this.lock.unlock();
        }

        // Wait for the running execution, so the job's dependencies are released only after it finishes.
        // On timeout interrupt it here: the executor is released after the job, so its own timeout would add up to this one.
        var wait = this.service.shutdownWait();
        if (wait != null && !this.awaitRunningExecution(wait)) {
            var thread = this.executionThread;
            if (thread != null) {
                logger.warn("JDK Job '{}#{}' execution did not finish in {}, interrupting it",
                    telemetry.jobClass().getCanonicalName(), telemetry.jobMethod(), wait);
                thread.interrupt();
            }
        }
        logger.info("JDK Job '{}#{}' stopped in {}", telemetry.jobClass().getCanonicalName(), telemetry.jobMethod(), TimeUtils.tookForLogging(started));
    }

    private boolean awaitRunningExecution(Duration wait) {
        try {
            if (!this.executionLock.tryLock() && !this.executionLock.tryLock(wait.toNanos(), TimeUnit.NANOSECONDS)) {
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        this.executionLock.unlock();
        return true;
    }
}
