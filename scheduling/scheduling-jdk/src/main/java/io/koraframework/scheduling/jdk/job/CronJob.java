package io.koraframework.scheduling.jdk.job;

import io.koraframework.application.graph.ValueOf;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.koraframework.scheduling.jdk.SchedulingJdkExecutor;
import io.koraframework.scheduling.jdk.util.CronExpression;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * A JDK scheduled job triggered by a CRON expression, see
 * {@link io.koraframework.scheduling.jdk.annotation.ScheduleJdkWithCron} for the expression format.
 */
public final class CronJob extends KoraJdkJob {

    private static final String FORMAT = """
        The JDK scheduler expects 5, 6 or 7 fields, the second and year fields are optional:
        ┌───────────── second (0-59, optional)
        │ ┌───────────── minute (0-59)
        │ │ ┌───────────── hour (0-23)
        │ │ │ ┌───────────── day of the month (1-31 or ?)
        │ │ │ │ ┌───────────── month (1-12 or JAN-DEC)
        │ │ │ │ │ ┌───────────── day of the week (1-7 or SUN-SAT, 0 and 1 are Sunday, or ?)
        │ │ │ │ │ │ ┌───────────── year (1970-2099 or ?, optional)
        │ │ │ │ │ │ │
        * * * * * * *
        Modifiers L, W, # and C are not supported.
        Examples:
          '0 0 15 * * ?' runs every day at 15:00
          '0 0 9-17 * * MON-FRI' runs every hour from 9:00 through 17:00 on weekdays
        See the Javadoc of @ScheduleJdkWithCron for details.""";

    /**
     * @param jobName job the settings belong to, named in the error about an invalid expression
     * @param cron    CRON expression
     * @param zoneId  time zone the expression is evaluated in, the JVM default time zone when {@code null}
     * @param enabled {@code false} when the job is disabled by the {@code enabled} key of its configuration
     */
    public record Settings(String jobName, String cron, @Nullable ZoneId zoneId, boolean enabled) implements JdkJobSettings {

        /**
         * @throws IllegalArgumentException when the expression is invalid, with a message that describes the expected format
         */
        public Settings {
            try {
                CronExpression.parse(cron);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid CRON expression '%s' for JDK job '%s': %s\n%s".formatted(cron, jobName, e.getMessage(), FORMAT), e);
            }
        }
    }

    private final Clock clock;
    private @Nullable ZonedDateTime fireTime;

    public CronJob(SchedulingTelemetry telemetry, SchedulingJdkExecutor service, Runnable command, CronExpression cron) {
        this(telemetry, service, command, cron, Clock.systemDefaultZone());
    }

    /**
     * @param cron    CRON expression, validated with an error message that describes the expected format
     * @param zoneId  time zone the expression is evaluated in, the JVM default time zone when {@code null}
     * @param enabled {@code false} when the job is disabled by the {@code enabled} key of its configuration
     * @throws IllegalArgumentException when the expression is invalid
     */
    public CronJob(SchedulingTelemetry telemetry, SchedulingJdkExecutor service, Runnable command, String cron, @Nullable ZoneId zoneId, boolean enabled) {
        this(() -> telemetry, service, command, constant(new Settings(jobName(telemetry), cron, zoneId, enabled)));
    }

    /**
     * A job that keeps running when a graph refresh changes its telemetry or settings: the changed settings apply to its next execution.
     */
    public CronJob(ValueOf<SchedulingTelemetry> telemetry, SchedulingJdkExecutor service, Runnable command, ValueOf<Settings> settings) {
        this(telemetry, service, command, settings, Clock.systemDefaultZone());
    }

    CronJob(SchedulingTelemetry telemetry, SchedulingJdkExecutor service, Runnable command, CronExpression cron, Clock clock) {
        this(() -> telemetry, service, command, constant(new Settings(jobName(telemetry), cron.toString(), null, true)), clock);
    }

    CronJob(ValueOf<SchedulingTelemetry> telemetry, SchedulingJdkExecutor service, Runnable command, ValueOf<Settings> settings, Clock clock) {
        super(telemetry, service, command, settings);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    void executionStarted() {
        this.fireTime = null;
    }

    @Override
    protected boolean rescheduleAfterRun() {
        return true;
    }

    @Override
    protected @Nullable ScheduledFuture<?> schedule(SchedulingJdkExecutor service, Runnable command) {
        var settings = (Settings) this.settings();
        return this.scheduleAfter(this.now(settings), settings, service, command);
    }

    /**
     * An execution whose time has come before the refresh, but which has not started yet, is not lost if the changed expression has it too.
     */
    @Override
    @Nullable ScheduledFuture<?> reschedule(SchedulingJdkExecutor service, Runnable command) {
        var settings = (Settings) this.settings();
        var now = this.now(settings);
        var isDue = this.fireTime != null && !this.fireTime.isAfter(now);
        var after = isDue ? this.fireTime.withZoneSameInstant(now.getZone()).minusNanos(1) : now;
        return this.scheduleAfter(after, settings, service, command);
    }

    private @Nullable ScheduledFuture<?> scheduleAfter(ZonedDateTime time, Settings settings, SchedulingJdkExecutor service, Runnable command) {
        var next = CronExpression.parse(settings.cron()).next(time);
        if (next == null) {
            this.fireTime = null;
            return null;
        }
        var delay = Duration.between(this.now(settings), next).toNanos();
        var future = service.scheduleOnce(command, Math.max(0, delay), TimeUnit.NANOSECONDS);
        this.fireTime = next;
        return future;
    }

    private ZonedDateTime now(Settings settings) {
        return ZonedDateTime.now(settings.zoneId() == null ? this.clock : this.clock.withZone(settings.zoneId()));
    }
}
