package io.koraframework.scheduling.jdk.job;

import io.koraframework.application.graph.ValueOf;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.koraframework.scheduling.jdk.SchedulingJdkExecutor;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class FixedRateJob extends KoraJdkJob {

    /**
     * @param jobName      job the settings belong to, named in the error about an invalid value
     * @param initialDelay time before the first execution, counted from the start of the job
     * @param period       time between the starts of two consecutive executions
     * @param enabled      {@code false} when the job is disabled by the {@code enabled} key of its configuration
     */
    public record Settings(String jobName, Duration initialDelay, Duration period, boolean enabled) implements JdkJobSettings {

        /**
         * @throws IllegalArgumentException when the job is enabled and the period is less than a millisecond
         */
        public Settings {
            Objects.requireNonNull(initialDelay);
            Objects.requireNonNull(period);
            if (enabled) {
                JdkJobSettings.requirePositive(jobName, "period", period);
            }
        }
    }

    public FixedRateJob(SchedulingTelemetry schedulingTelemetry, SchedulingJdkExecutor service, Runnable command, Duration initialDelay, Duration period) {
        this(schedulingTelemetry, service, command, initialDelay, period, true);
    }

    public FixedRateJob(SchedulingTelemetry schedulingTelemetry, SchedulingJdkExecutor service, Runnable command, Duration initialDelay, Duration period, boolean enabled) {
        this(() -> schedulingTelemetry, service, command, constant(new Settings(jobName(schedulingTelemetry), initialDelay, period, enabled)));
    }

    /**
     * A job that keeps running when a graph refresh changes its telemetry or settings: the changed settings apply to its next execution.
     */
    public FixedRateJob(ValueOf<SchedulingTelemetry> telemetry, SchedulingJdkExecutor service, Runnable command, ValueOf<Settings> settings) {
        super(telemetry, service, command, settings);
    }

    @Override
    protected ScheduledFuture<?> schedule(SchedulingJdkExecutor service, Runnable command) {
        var settings = (Settings) this.settings();
        return service.scheduleAtFixedRate(command, settings.initialDelay().toMillis(), settings.period().toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    ScheduledFuture<?> reschedule(SchedulingJdkExecutor service, Runnable command) {
        var settings = (Settings) this.settings();
        var next = this.millisLeftSinceStart(this.executed() ? settings.period() : settings.initialDelay());
        return service.scheduleAtFixedRate(command, next, settings.period().toMillis(), TimeUnit.MILLISECONDS);
    }
}
