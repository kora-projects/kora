package io.koraframework.scheduling.jdk.job;

import io.koraframework.application.graph.Lifecycle;
import io.koraframework.application.graph.RefreshListener;
import io.koraframework.application.graph.ValueOf;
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
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;

public abstract class KoraJdkJob implements Lifecycle, RefreshListener {

    private static final long NOT_RUNNING = -1;

    private final Logger logger;
    private final String jobName;

    private final ReentrantLock lock = new ReentrantLock(true);
    private final ReentrantLock executionLock = new ReentrantLock(true);

    private final ValueOf<SchedulingTelemetry> telemetry;
    private final SchedulingJdkExecutor service;
    private final Runnable command;
    private final ValueOf<? extends JdkJobSettings> settings;

    // Fields below are guarded by lock.
    private @Nullable JdkJobSettings currentSettings;
    private @Nullable JdkJobSettings plannedSettings;
    private @Nullable ScheduledFuture<?> scheduledFuture;
    private long generation;
    private long runningGeneration = NOT_RUNNING;
    private boolean executed;
    private long lastStarted;
    private long lastFinished;

    public KoraJdkJob(SchedulingTelemetry telemetry, SchedulingJdkExecutor service, Runnable command) {
        this(telemetry, service, command, true);
    }

    /**
     * @param enabled {@code false} when the job is disabled by the {@code enabled} key of its configuration and is never scheduled
     */
    public KoraJdkJob(SchedulingTelemetry telemetry, SchedulingJdkExecutor service, Runnable command, boolean enabled) {
        this(() -> telemetry, service, command, KoraJdkJob.<JdkJobSettings>constant(() -> enabled));
    }

    /**
     * @param telemetry telemetry of the job, read before every execution
     * @param settings  settings of the job, read when the job is started and after every graph refresh
     */
    KoraJdkJob(ValueOf<SchedulingTelemetry> telemetry, SchedulingJdkExecutor service, Runnable command, ValueOf<? extends JdkJobSettings> settings) {
        var jobTelemetry = telemetry.get();
        this.logger = LoggerFactory.getLogger(jobTelemetry.jobClass());
        this.jobName = jobName(jobTelemetry);
        this.telemetry = telemetry;
        this.service = service;
        this.command = command;
        this.settings = settings;
    }

    static <T extends JdkJobSettings> ValueOf<T> constant(T settings) {
        return () -> settings;
    }

    static String jobName(SchedulingTelemetry telemetry) {
        return telemetry.jobClass().getCanonicalName() + "#" + telemetry.jobMethod();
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

    /**
     * Schedules the next execution of a started job with its changed settings. The time that has already passed
     * since the last execution, or since the start of a job that has not been executed yet, counts.
     */
    @Nullable ScheduledFuture<?> reschedule(SchedulingJdkExecutor service, Runnable command) {
        return this.schedule(service, command);
    }

    /**
     * Whether an executed job has nothing left to schedule.
     */
    boolean runsOnce() {
        return false;
    }

    /**
     * Called when an execution starts, before the job is executed.
     */
    void executionStarted() {}

    final JdkJobSettings settings() {
        return Objects.requireNonNull(this.currentSettings);
    }

    final boolean executed() {
        return this.executed;
    }

    /**
     * Milliseconds left until the interval since the last start of the job or of its execution passes.
     */
    final long millisLeftSinceStart(Duration interval) {
        return millisLeft(this.lastStarted, interval);
    }

    /**
     * Milliseconds left until the interval since the start of the job or the end of its last execution passes.
     */
    final long millisLeftSinceFinish(Duration interval) {
        return millisLeft(this.lastFinished, interval);
    }

    private static long millisLeft(long from, Duration interval) {
        var left = interval.minusNanos(System.nanoTime() - from);
        var roundedUp = left.plusNanos(999_999).toMillis();
        return Math.max(0, roundedUp);
    }

    /**
     * Called while holding the lock. When the executor rejects the new plan, the previous one stays in force.
     */
    private void plan(BiFunction<SchedulingJdkExecutor, Runnable, @Nullable ScheduledFuture<?>> scheduling) {
        final long generation = this.generation + 1;
        var future = scheduling.apply(this.service, () -> this.runJob(generation));
        this.cancelPlannedExecution();
        this.scheduledFuture = future;
        this.plannedSettings = this.currentSettings;
        if (future == null) {
            logger.warn("JDK Job '{}' won't be scheduled because it has no next fire time", this.jobName);
        }
    }

    private void cancelPlannedExecution() {
        this.generation++;
        this.plannedSettings = null;
        var future = this.scheduledFuture;
        this.scheduledFuture = null;
        if (future != null) {
            future.cancel(false);
        }
    }

    private void startSchedule() {
        this.executed = false;
        this.lastStarted = System.nanoTime();
        this.lastFinished = this.lastStarted;
        this.plan(this::schedule);
    }

    private void applyCurrentSettings() {
        var settings = this.settings();
        if (this.executed && this.runsOnce() || settings.equals(this.plannedSettings)) {
            return;
        }
        if (!settings.enabled()) {
            if (this.plannedSettings != null) {
                this.cancelPlannedExecution();
                logger.info("JDK Job '{}' is disabled by changed configuration and won't be scheduled", this.jobName);
            }
            return;
        }
        try {
            if (this.plannedSettings == null) {
                this.startSchedule();
            } else {
                this.plan(this::reschedule);
            }
            logger.info("JDK Job '{}' next execution is planned with changed configuration", this.jobName);
        } catch (RuntimeException e) {
            if (this.plannedSettings != null) {
                this.currentSettings = this.plannedSettings;
            }
            logger.warn("JDK Job '{}' can't be scheduled with changed configuration, its previous schedule is kept", this.jobName, e);
        }
    }

    @Override
    public final void init() {
        this.lock.lock();
        try {
            if (this.currentSettings != null) {
                return;
            }
            this.currentSettings = this.settings.get();
            if (!this.currentSettings.enabled()) {
                logger.info("JDK Job '{}' is disabled by configuration and won't be scheduled", this.jobName);
                return;
            }
            logger.debug("JDK Job '{}' starting...", this.jobName);
            final long started = TimeUtils.started();

            try {
                this.startSchedule();
            } catch (RuntimeException | Error e) {
                this.currentSettings = null;
                throw e;
            }

            if (this.scheduledFuture != null) {
                logger.info("JDK Job '{}' started in {}", this.jobName, TimeUtils.tookForLogging(started));
            }
        } finally {
            this.lock.unlock();
        }
    }

    /**
     * Applies changed settings to the next execution. The running execution is neither interrupted nor awaited:
     * the next one is planned when it finishes. A one-time job that has already been executed is not executed again.
     */
    @Override
    public final void graphRefreshed() {
        this.lock.lock();
        try {
            if (this.currentSettings == null) {
                return;
            }
            this.currentSettings = this.settings.get();
            if (this.runningGeneration != this.generation) {
                this.applyCurrentSettings();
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
        try {
            if (!this.startExecution(generation)) {
                return;
            }
            var completed = false;
            try {
                this.execute();
                completed = true;
            } finally {
                this.finishExecution(generation, completed);
            }
        } finally {
            this.executionLock.unlock();
        }
    }

    private boolean startExecution(long generation) {
        this.lock.lock();
        try {
            if (this.generation != generation) {
                return false;
            }
            this.runningGeneration = generation;
            this.executed = true;
            this.lastStarted = System.nanoTime();
            this.executionStarted();
            return true;
        } finally {
            this.lock.unlock();
        }
    }

    private void finishExecution(long generation, boolean completed) {
        // jakiri-ignore[lock-order]: runJob is only called by executor threads, which hold no lock of the job, so executionLock is always taken first, https://github.com/PfauLabs/jakiri/issues/114
        this.lock.lock();
        try {
            this.runningGeneration = NOT_RUNNING;
            this.lastFinished = System.nanoTime();
            if (!completed || this.generation != generation) {
                return;
            }
            if (this.rescheduleAfterRun() && this.settings().enabled()) {
                this.scheduledFuture = null;
                this.plan(this::schedule);
            } else {
                this.applyCurrentSettings();
            }
        } finally {
            this.lock.unlock();
        }
    }

    private void execute() {
        final SchedulingTelemetry telemetry;
        try {
            telemetry = this.telemetry.get();
        } catch (RuntimeException e) {
            logger.warn("JDK Job '{}' execution is skipped because its telemetry is not available", this.jobName, e);
            return;
        }
        ScopedValue.where(io.koraframework.logging.common.MDC.VALUE, new io.koraframework.logging.common.MDC())
            .where(OpentelemetryContext.VALUE, io.opentelemetry.context.Context.root())
            .run(() -> {
                MDC.clear();
                var observation = telemetry.observe();
                ScopedValue.where(Observation.VALUE, observation)
                    .where(OpentelemetryContext.VALUE, io.opentelemetry.context.Context.root().with(observation.span()))
                    .run(() -> {
                        observation.observeRun();
                        try {
                            this.command.run();
                        } catch (Throwable e) {
                            observation.observeError(e);
                            // Not rethrown: that would cancel the repeating schedule, so nothing else would log it
                            if (!telemetry.isLoggingEnabled()) {
                                logger.warn("JDK Job '{}' execution failed", this.jobName, e);
                            }
                        } finally {
                            observation.end();
                        }
                    });
            });
    }

    @Override
    public final void release() {
        // Running work is drained by the executor using its shared shutdown deadline.
        logger.debug("JDK Job '{}' stopping...", this.jobName);
        final long started = TimeUtils.started();

        this.lock.lock();
        try {
            var settings = this.currentSettings;
            if (settings == null) {
                return;
            }
            this.currentSettings = null;
            this.cancelPlannedExecution();

            if (settings.enabled()) {
                logger.info("JDK Job '{}' stopped in {}", this.jobName, TimeUtils.tookForLogging(started));
            }
        } finally {
            this.lock.unlock();
        }
    }
}
