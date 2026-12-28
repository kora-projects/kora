package io.koraframework.scheduling.jdk.job;

import io.koraframework.application.graph.ValueOf;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.koraframework.scheduling.jdk.SchedulingJdkExecutor;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class FixedDelayJob extends KoraJdkJob {

    /**
     * @param jobName      job the settings belong to, named in the error about an invalid value
     * @param initialDelay time before the first execution, counted from the start of the job
     * @param delay        time between the end of an execution and the start of the next one
     * @param enabled      {@code false} when the job is disabled by the {@code enabled} key of its configuration
     */
    public record Settings(String jobName, Duration initialDelay, Duration delay, boolean enabled) implements JdkJobSettings {

        /**
         * @throws IllegalArgumentException when the job is enabled and the delay is less than a millisecond
         */
        public Settings {
            Objects.requireNonNull(initialDelay);
            Objects.requireNonNull(delay);
            if (enabled) {
                JdkJobSettings.requirePositive(jobName, "delay", delay);
            }
        }
    }

    public FixedDelayJob(SchedulingTelemetry schedulingTelemetry, SchedulingJdkExecutor service, Runnable command, Duration initialDelay, Duration delay) {
        this(schedulingTelemetry, service, command, initialDelay, delay, true);
    }

    public FixedDelayJob(SchedulingTelemetry schedulingTelemetry, SchedulingJdkExecutor service, Runnable command, Duration initialDelay, Duration delay, boolean enabled) {
        this(() -> schedulingTelemetry, service, command, constant(new Settings(jobName(schedulingTelemetry), initialDelay, delay, enabled)));
    }

    /**
     * A job that keeps running when a graph refresh changes its telemetry or settings: the changed settings apply to its next execution.
     */
    public FixedDelayJob(ValueOf<SchedulingTelemetry> telemetry, SchedulingJdkExecutor service, Runnable command, ValueOf<Settings> settings) {
        super(telemetry, service, command, settings);
    }

    @Override
    protected ScheduledFuture<?> schedule(SchedulingJdkExecutor service, Runnable command) {
        var settings = (Settings) this.settings();
        return service.scheduleWithFixedDelay(command, settings.initialDelay().toMillis(), settings.delay().toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    ScheduledFuture<?> reschedule(SchedulingJdkExecutor service, Runnable command) {
        var settings = (Settings) this.settings();
        var next = this.millisLeftSinceFinish(this.executed() ? settings.delay() : settings.initialDelay());
        return service.scheduleWithFixedDelay(command, next, settings.delay().toMillis(), TimeUnit.MILLISECONDS);
    }
}
