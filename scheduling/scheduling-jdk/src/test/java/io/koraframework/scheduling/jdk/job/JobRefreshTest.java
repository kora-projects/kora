package io.koraframework.scheduling.jdk.job;

import io.koraframework.scheduling.common.telemetry.SchedulingObservation;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.koraframework.scheduling.jdk.SchedulingJdkExecutor;
import io.opentelemetry.api.trace.Span;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobRefreshTest {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration TOLERANCE = Duration.ofSeconds(10);

    private record Plan(Runnable execution, Duration delay, Duration interval, ScheduledFuture<?> future) {}

    private final SchedulingJdkExecutor executor = mock(SchedulingJdkExecutor.class);
    private final AtomicReference<SchedulingTelemetry> telemetry = new AtomicReference<>(telemetry());
    private boolean telemetryAvailable = true;
    private final List<Plan> plans = new ArrayList<>();
    private final AtomicReference<Runnable> command = new AtomicReference<>(mock(Runnable.class));

    @BeforeEach
    void setup() {
        doAnswer(i -> plan(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3)))
            .when(this.executor).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any());
        doAnswer(i -> plan(i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3)))
            .when(this.executor).scheduleAtFixedRate(any(), anyLong(), anyLong(), any());
        doAnswer(i -> plan(i.getArgument(0), i.getArgument(1), 0, i.getArgument(2)))
            .when(this.executor).scheduleOnce(any(), anyLong(), any());
    }

    @Test
    void fixedDelayCountsFromTheEndOfTheLastExecution() {
        this.command.set(() -> sleep(300));
        var settings = new AtomicReference<>(fixedDelay(HOUR.multipliedBy(5), HOUR, true));
        var job = fixedDelayJob(settings);
        job.init();

        settings.set(fixedDelay(HOUR.multipliedBy(3), HOUR, true));
        job.graphRefreshed();
        assertThat(this.plans).hasSize(2);
        assertThat(this.plans.get(1).delay()).isCloseTo(HOUR.multipliedBy(3), TOLERANCE);

        this.plans.get(1).execution().run();
        sleep(20);
        settings.set(fixedDelay(HOUR.multipliedBy(3), Duration.ofSeconds(10), true));
        job.graphRefreshed();
        assertThat(this.plans.get(2).delay()).isBetween(Duration.ofMillis(9701), Duration.ofMillis(9980));

        settings.set(fixedDelay(HOUR.multipliedBy(3), Duration.ofMillis(1), true));
        job.graphRefreshed();
        assertThat(this.plans.get(3).delay()).isZero();
        assertThat(this.plans.get(3).interval()).isEqualTo(Duration.ofMillis(1));
    }

    @Test
    void fixedRateCountsFromTheStartOfTheLastExecution() {
        this.command.set(() -> sleep(300));
        var settings = new AtomicReference<>(new FixedRateJob.Settings("job", Duration.ZERO, HOUR, true));
        var job = new FixedRateJob(this::currentTelemetry, this.executor, this::runCommand, settings::get);
        job.init();
        this.plans.getFirst().execution().run();

        settings.set(new FixedRateJob.Settings("job", Duration.ZERO, Duration.ofMillis(300), true));
        job.graphRefreshed();

        assertThat(this.plans).hasSize(2);
        assertThat(this.plans.get(1).delay()).isZero();
        assertThat(this.plans.get(1).interval()).isEqualTo(Duration.ofMillis(300));
    }

    @Test
    void executionReplacedByRefreshDoesNotRun() {
        var settings = new AtomicReference<>(fixedDelay(Duration.ZERO, HOUR, true));
        var job = fixedDelayJob(settings);
        job.init();

        settings.set(fixedDelay(Duration.ZERO, HOUR.multipliedBy(2), true));
        job.graphRefreshed();
        settings.set(fixedDelay(Duration.ZERO, HOUR.multipliedBy(3), true));
        job.graphRefreshed();

        this.plans.forEach(plan -> plan.execution().run());
        verify(this.command.get(), times(1)).run();
        verify(this.plans.get(0).future()).cancel(false);
        verify(this.plans.get(1).future()).cancel(false);
        verify(this.plans.get(2).future(), never()).cancel(false);
    }

    @Test
    void refreshDuringExecutionPlansNextOneWithLatestSettingsWhenItFinishes() {
        var settings = new AtomicReference<>(fixedDelay(Duration.ZERO, HOUR, true));
        var job = fixedDelayJob(settings);
        this.command.set(() -> {
            settings.set(fixedDelay(Duration.ZERO, HOUR, false));
            job.graphRefreshed();
            settings.set(fixedDelay(Duration.ZERO, HOUR.multipliedBy(2), true));
            job.graphRefreshed();
            assertThat(this.plans).hasSize(1);
        });
        job.init();

        this.plans.getFirst().execution().run();

        verify(this.plans.getFirst().future(), times(1)).cancel(false);
        assertThat(this.plans).hasSize(2);
        assertThat(this.plans.get(1).delay()).isCloseTo(HOUR.multipliedBy(2), TOLERANCE);
    }

    @Test
    void jobDisabledDuringExecutionIsNotPlannedUntilEnabled() {
        var settings = new AtomicReference<>(fixedDelay(Duration.ofMinutes(1), HOUR, true));
        var job = fixedDelayJob(settings);
        this.command.set(() -> {
            settings.set(fixedDelay(Duration.ofMinutes(1), HOUR, false));
            job.graphRefreshed();
        });
        job.init();
        this.plans.getFirst().execution().run();
        assertThat(this.plans).hasSize(1);

        settings.set(fixedDelay(Duration.ofMinutes(1), HOUR, true));
        job.graphRefreshed();
        assertThat(this.plans).hasSize(2);
        assertThat(this.plans.get(1).delay()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void scheduleIsKeptWhenExecutorRejectsChangedSettings() {
        var settings = new AtomicReference<>(fixedDelay(Duration.ZERO, HOUR, true));
        var job = fixedDelayJob(settings);
        job.init();
        doThrow(new RejectedExecutionException("unsupported delay"))
            .when(this.executor).scheduleWithFixedDelay(any(), anyLong(), eq(1L), any());

        settings.set(fixedDelay(Duration.ZERO, Duration.ofMillis(1), true));
        job.graphRefreshed();
        this.plans.getFirst().execution().run();

        verify(this.command.get()).run();
        verify(this.plans.getFirst().future(), never()).cancel(false);
        job.release();
        verify(this.plans.getFirst().future()).cancel(false);
    }

    @Test
    void executionIsSkippedWhileTelemetryIsNotAvailable() {
        var job = fixedDelayJob(new AtomicReference<>(fixedDelay(Duration.ZERO, HOUR, true)));
        job.init();

        this.telemetryAvailable = false;
        this.plans.getFirst().execution().run();
        verify(this.command.get(), never()).run();

        this.telemetryAvailable = true;
        this.plans.getFirst().execution().run();
        verify(this.command.get()).run();
    }

    @Test
    void refreshAfterReleaseDoesNotScheduleJob() {
        var settings = new AtomicReference<>(fixedDelay(Duration.ZERO, HOUR, true));
        var job = fixedDelayJob(settings);
        this.command.set(() -> {
            settings.set(fixedDelay(Duration.ZERO, HOUR.multipliedBy(2), true));
            job.graphRefreshed();
            job.release();
        });
        job.init();
        this.plans.getFirst().execution().run();

        settings.set(fixedDelay(Duration.ZERO, HOUR.multipliedBy(3), true));
        job.graphRefreshed();

        assertThat(this.plans).hasSize(1);
    }

    @Test
    void changedTelemetryIsUsedByNextExecutionOfTheSamePlan() {
        var job = fixedDelayJob(new AtomicReference<>(fixedDelay(Duration.ZERO, HOUR, true)));
        job.init();
        var previous = this.telemetry.get();
        this.telemetry.set(telemetry());
        job.graphRefreshed();

        this.plans.getFirst().execution().run();

        assertThat(this.plans).hasSize(1);
        verify(previous, never()).observe();
        verify(this.telemetry.get()).observe();
    }

    @Test
    void oneTimeJobIsPlannedAgainOnlyUntilItIsExecuted() {
        var settings = new AtomicReference<>(new RunOnceJob.Settings(HOUR, true));
        var job = new RunOnceJob(this::currentTelemetry, this.executor, this::runCommand, settings::get);
        this.command.set(() -> {
            settings.set(new RunOnceJob.Settings(HOUR.multipliedBy(3), true));
            job.graphRefreshed();
        });
        job.init();

        settings.set(new RunOnceJob.Settings(HOUR.multipliedBy(2), true));
        job.graphRefreshed();
        assertThat(this.plans).hasSize(2);
        assertThat(this.plans.get(1).delay()).isCloseTo(HOUR.multipliedBy(2), TOLERANCE);

        this.plans.get(1).execution().run();
        settings.set(new RunOnceJob.Settings(HOUR, false));
        job.graphRefreshed();
        settings.set(new RunOnceJob.Settings(HOUR, true));
        job.graphRefreshed();

        assertThat(this.plans).hasSize(2);
    }

    @Test
    void cronExecutionThatIsAlreadyDueSurvivesRefresh() {
        var clock = mock(Clock.class);
        when(clock.withZone(any())).thenReturn(clock);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(clock.instant()).thenReturn(Instant.parse("2026-09-16T11:59:00Z"));
        var settings = new AtomicReference<>(cron("0 0 12 * * ?"));
        var job = new CronJob(this::currentTelemetry, this.executor, this::runCommand, settings::get, clock);
        job.init();
        assertThat(this.plans.getFirst().delay()).isEqualTo(Duration.ofMinutes(1));

        settings.set(cron("0 0 12,18 * * ?"));
        job.graphRefreshed();
        assertThat(this.plans.get(1).delay()).isEqualTo(Duration.ofMinutes(1));

        when(clock.instant()).thenReturn(Instant.parse("2026-09-16T12:00:00.005Z"));
        settings.set(cron("0 0 12,20 * * ?"));
        job.graphRefreshed();
        assertThat(this.plans.get(2).delay()).isZero();

        this.plans.get(2).execution().run();
        assertThat(this.plans.get(3).delay()).isEqualTo(Duration.ofHours(8).minusMillis(5));

        settings.set(cron("0 0 12,18 * * ?"));
        job.graphRefreshed();
        assertThat(this.plans.get(4).delay()).isEqualTo(Duration.ofHours(6).minusMillis(5));
        verify(this.command.get(), times(1)).run();
    }

    private static FixedDelayJob.Settings fixedDelay(Duration initialDelay, Duration delay, boolean enabled) {
        return new FixedDelayJob.Settings("job", initialDelay, delay, enabled);
    }

    private static CronJob.Settings cron(String cron) {
        return new CronJob.Settings("job", cron, ZoneId.of("UTC"), true);
    }

    private FixedDelayJob fixedDelayJob(AtomicReference<FixedDelayJob.Settings> settings) {
        return new FixedDelayJob(this::currentTelemetry, this.executor, this::runCommand, settings::get);
    }

    private SchedulingTelemetry currentTelemetry() {
        if (!this.telemetryAvailable) {
            throw new IllegalStateException("Graph node value was not initialized because condition failed");
        }
        return this.telemetry.get();
    }

    private void runCommand() {
        this.command.get().run();
    }

    private ScheduledFuture<?> plan(Runnable execution, long delay, long interval, TimeUnit unit) {
        var plan = new Plan(execution, Duration.of(delay, unit.toChronoUnit()), Duration.of(interval, unit.toChronoUnit()), mock(ScheduledFuture.class));
        this.plans.add(plan);
        return plan.future();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static SchedulingTelemetry telemetry() {
        var telemetry = mock(SchedulingTelemetry.class);
        var observation = mock(SchedulingObservation.class);
        doReturn(JobRefreshTest.class).when(telemetry).jobClass();
        when(telemetry.jobMethod()).thenReturn("job");
        when(telemetry.observe()).thenReturn(observation);
        when(observation.span()).thenReturn(Span.getInvalid());
        return telemetry;
    }
}
