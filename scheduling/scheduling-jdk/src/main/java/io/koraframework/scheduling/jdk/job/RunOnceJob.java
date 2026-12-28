package io.koraframework.scheduling.jdk.job;

import io.koraframework.application.graph.ValueOf;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.koraframework.scheduling.jdk.SchedulingJdkExecutor;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class RunOnceJob extends KoraJdkJob {

    /**
     * @param delay   time before the execution, counted from the start of the job
     * @param enabled {@code false} when the job is disabled by the {@code enabled} key of its configuration
     */
    public record Settings(Duration delay, boolean enabled) implements JdkJobSettings {

        public Settings {
            Objects.requireNonNull(delay);
        }
    }

    public RunOnceJob(SchedulingTelemetry schedulingTelemetry, SchedulingJdkExecutor service, Runnable command, Duration delay) {
        this(schedulingTelemetry, service, command, delay, true);
    }

    public RunOnceJob(SchedulingTelemetry schedulingTelemetry, SchedulingJdkExecutor service, Runnable command, Duration delay, boolean enabled) {
        this(() -> schedulingTelemetry, service, command, constant(new Settings(delay, enabled)));
    }

    /**
     * A job that a graph refresh does not start again: changed settings apply only until the job has been executed.
     */
    public RunOnceJob(ValueOf<SchedulingTelemetry> telemetry, SchedulingJdkExecutor service, Runnable command, ValueOf<Settings> settings) {
        super(telemetry, service, command, settings);
    }

    @Override
    protected ScheduledFuture<?> schedule(SchedulingJdkExecutor service, Runnable command) {
        var settings = (Settings) this.settings();
        return service.scheduleOnce(command, settings.delay().toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    ScheduledFuture<?> reschedule(SchedulingJdkExecutor service, Runnable command) {
        var settings = (Settings) this.settings();
        return service.scheduleOnce(command, this.millisLeftSinceStart(settings.delay()), TimeUnit.MILLISECONDS);
    }

    @Override
    boolean runsOnce() {
        return true;
    }
}
