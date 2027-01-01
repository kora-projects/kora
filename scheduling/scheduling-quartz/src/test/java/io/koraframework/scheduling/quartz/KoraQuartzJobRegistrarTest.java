package io.koraframework.scheduling.quartz;

import io.koraframework.application.graph.ValueOf;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.koraframework.scheduling.common.telemetry.impl.NoopSchedulingObservation;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.quartz.JobExecutionContext;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.mockito.Mockito.when;

class KoraQuartzJobRegistrarTest {

    @Test
    void testRegistrarWorks() throws Exception {
        java.util.logging.Logger.getLogger("org.quartz").setLevel(java.util.logging.Level.OFF);
        var telemetry = Mockito.mock(SchedulingTelemetry.class);
        when(telemetry.observe()).thenReturn(NoopSchedulingObservation.INSTANCE);
        var trigger1 = TriggerBuilder.newTrigger()
            .withIdentity(UUID.randomUUID().toString())
            .withSchedule(SimpleScheduleBuilder.repeatSecondlyForever())
            .build();
        var trigger2 = TriggerBuilder.newTrigger()
            .withIdentity(UUID.randomUUID().toString())
            .withSchedule(SimpleScheduleBuilder.repeatSecondlyForever())
            .build();
        var trigger3 = TriggerBuilder.newTrigger()
            .withIdentity(UUID.randomUUID().toString())
            .withSchedule(SimpleScheduleBuilder.repeatSecondlyForever())
            .build();

        var fires = new ConcurrentHashMap<Schedule, BlockingQueue<Instant>>();
        Consumer<JobExecutionContext> job = ctx -> firesOf(fires, ctx.getTrigger()).add(ctx.getScheduledFireTime().toInstant());

        var testJob = new TestValueOf<KoraQuartzJob>();
        testJob.value = new TestJob(telemetry, job, List.of(trigger1, trigger2, trigger3));

        var jobFactory = new KoraQuartzJobFactory(List.of(testJob));
        var properties = new Properties();
        properties.setProperty("org.quartz.threadPool.threadCount", "1");
        var scheduler = new KoraQuartzScheduler(jobFactory, properties, new QuartzConfig() {});
        try {
            scheduler.init();

            var registrar = new KoraQuartzJobRegistrar(List.of(testJob), scheduler.value(), new QuartzConfig() {});

            try {
                registrar.init();
                Assertions.assertThat(scheduler.value().getTriggersOfJob(KoraQuartzJobRegistrar.jobKey(TestJob.class)))
                    .extracting(Trigger::getKey)
                    .containsExactlyInAnyOrder(trigger1.getKey(), trigger2.getKey(), trigger3.getKey());
                for (var trigger : List.of(trigger1, trigger2, trigger3)) {
                    assertFires(firesOf(fires, trigger), 5, Duration.ofSeconds(1));
                }

                var newTrigger = TriggerBuilder.newTrigger()
                    .withIdentity(UUID.randomUUID().toString())
                    .withSchedule(SimpleScheduleBuilder.repeatSecondlyForever())
                    .build();
                var changedTrigger = trigger2.getTriggerBuilder()
                    .withSchedule(SimpleScheduleBuilder.repeatSecondlyForever(2))
                    .build();
                testJob.value = new TestJob(telemetry, job, List.of(trigger1, changedTrigger, newTrigger));

                registrar.graphRefreshed();
                fires.values().forEach(Collection::clear);
                Assertions.assertThat(scheduler.value().getTriggersOfJob(KoraQuartzJobRegistrar.jobKey(TestJob.class)))
                    .extracting(Trigger::getKey)
                    .containsExactlyInAnyOrder(trigger1.getKey(), changedTrigger.getKey(), newTrigger.getKey());
                assertFires(firesOf(fires, trigger1), 5, Duration.ofSeconds(1));
                assertFires(firesOf(fires, newTrigger), 5, Duration.ofSeconds(1));
                assertFires(firesOf(fires, changedTrigger), 5, Duration.ofSeconds(2));
            } finally {
                registrar.release();
            }
        } finally {
            scheduler.release();
        }
    }

    private record Schedule(TriggerKey key, long repeatInterval) {}

    private static BlockingQueue<Instant> firesOf(Map<Schedule, BlockingQueue<Instant>> fires, Trigger trigger) {
        return fires.computeIfAbsent(new Schedule(trigger.getKey(), ((SimpleTrigger) trigger).getRepeatInterval()), _ -> new LinkedBlockingQueue<>());
    }

    private static void assertFires(BlockingQueue<Instant> fires, int count, Duration interval) throws InterruptedException {
        var previous = fires.poll(30, TimeUnit.SECONDS);
        Assertions.assertThat(previous).isNotNull();
        for (int i = 1; i < count; i++) {
            var next = fires.poll(30, TimeUnit.SECONDS);
            Assertions.assertThat(next).isEqualTo(previous.plus(interval));
            previous = next;
        }
    }

    private static class TestJob extends KoraQuartzJob {

        public TestJob(SchedulingTelemetry telemetry, Consumer<JobExecutionContext> job, List<Trigger> trigger) {
            super(telemetry, job, trigger);
        }
    }

    private static class TestValueOf<T> implements ValueOf<T> {
        private volatile T value;

        @Override
        public T get() {
            return value;
        }
    }
}
