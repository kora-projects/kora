package io.koraframework.scheduling.annotation.processor;

import io.koraframework.annotation.processor.common.AbstractAnnotationProcessorTest;
import io.koraframework.application.graph.ApplicationGraphDraw;
import io.koraframework.application.graph.InitializedGraph;
import io.koraframework.config.annotation.processor.processor.ConfigParserAnnotationProcessor;
import io.koraframework.config.common.Config;
import io.koraframework.config.common.util.ConfigMappingUtils;
import io.koraframework.kora.app.annotation.processor.KoraAppProcessor;
import io.koraframework.scheduling.jdk.job.KoraJdkJob;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(60)
public class JdkJobRefreshTest extends AbstractAnnotationProcessorTest {

    private static final Duration NO_EXECUTION = Duration.ofMillis(1500);

    private static volatile Map<String, ?> config;
    private static volatile Semaphore started;
    private static volatile Semaphore finish;
    private static final AtomicInteger running = new AtomicInteger();
    private static final AtomicInteger maxRunning = new AtomicInteger();

    private ApplicationGraphDraw draw;
    private InitializedGraph graph;

    public static Config config() {
        return ConfigMappingUtils.fromMap(config);
    }

    public static void execute() throws InterruptedException {
        maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
        started.release();
        try {
            finish.acquire();
        } finally {
            running.decrementAndGet();
        }
    }

    @BeforeEach
    void reset() {
        started = new Semaphore(0);
        finish = new Semaphore(0);
        running.set(0);
        maxRunning.set(0);
    }

    @AfterEach
    void release() throws Exception {
        finish.release(1000);
        if (this.graph != null) {
            this.graph.release();
        }
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
        ScheduleJdkWithFixedDelay, delay,        20ms,        30ms
        ScheduleJdkWithFixedDelay, initialDelay, 1ms,         2ms
        ScheduleJdkAtFixedRate,    period,       20ms,        30ms
        ScheduleJdkOnce,           delay,        1ms,         2ms
        ScheduleJdkWithCron,       cron,         * * * * * *, */1 * * * * *
        """)
    void changedSettingsDoNotRecreateRunningJob(String annotation, String key, String before, String after) throws Exception {
        start(annotation, settings(annotation, key, before));
        assertStarted();
        var job = job();

        refresh(Map.of("jobs", Map.of("job", settings(annotation, key, after))));

        assertNotStarted();
        finish.release();
        if (annotation.equals("ScheduleJdkOnce")) {
            assertNotStarted();
        } else {
            assertStarted();
        }
        assertThat(maxRunning).hasValue(1);
        assertThat(job()).isSameAs(job);
    }

    @ParameterizedTest
    @CsvSource({"jdk", "telemetry", "zone"})
    void changedSchedulerSettingsDoNotRecreateRunningJob(String section) throws Exception {
        var settings = settings("ScheduleJdkWithCron", "cron", "* * * * * *");
        start("ScheduleJdkWithCron", settings);
        assertStarted();
        var job = job();

        refresh(Map.of(
            "jobs", Map.of("job", settings),
            "scheduling", switch (section) {
                case "jdk" -> Map.of("jdk", Map.of("shutdownWait", "10s", "executionParallelism", "5"));
                case "telemetry" -> Map.of("telemetry", Map.of("logging", Map.of("enabled", "true")));
                default -> Map.of("zone", "Asia/Tokyo");
            }
        ));

        assertNotStarted();
        finish.release();
        assertStarted();
        assertThat(maxRunning).hasValue(1);
        assertThat(job()).isSameAs(job);
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
        ScheduleJdkWithFixedDelay, delay,  0ms,     delay
        ScheduleJdkAtFixedRate,    period, 0ms,     period
        ScheduleJdkWithCron,       cron,   L * * *, Invalid CRON expression 'L * * *'
        """)
    void invalidSettingsFailRefreshAndKeepSchedule(String annotation, String key, String invalid, String message) throws Exception {
        start(annotation, settings(annotation, key, annotation.equals("ScheduleJdkWithCron") ? "* * * * * *" : "20ms"));
        assertStarted();
        var job = job();

        assertThatThrownBy(() -> refresh(Map.of("jobs", Map.of("job", settings(annotation, key, invalid)))))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining(message);

        assertThat(job()).isSameAs(job);
        finish.release();
        assertStarted();
    }

    @Test
    void jobIsSwitchedOffAndOnByRefresh() throws Exception {
        start("ScheduleJdkWithFixedDelay", Map.of("delay", "20ms", "enabled", "false"));
        assertNotStarted();

        refresh(Map.of("jobs", Map.of("job", Map.of("delay", "20ms", "enabled", "true"))));
        assertStarted();

        refresh(Map.of("jobs", Map.of("job", Map.of("delay", "20ms", "enabled", "false"))));
        finish.release();
        assertNotStarted();
    }

    private static Map<String, String> settings(String annotation, String key, String value) {
        return annotation.equals("ScheduleJdkWithFixedDelay") && !key.equals("delay")
            ? Map.of(key, value, "delay", "20ms")
            : Map.of(key, value);
    }

    private void start(String annotation, Map<String, String> settings) {
        config = Map.of("jobs", Map.of("job", settings));
        compile(List.of(new KoraAppProcessor(), new SchedulingAnnotationProcessor(), new ConfigParserAnnotationProcessor()), """
            @KoraApp
            public interface JobApplication extends io.koraframework.scheduling.jdk.SchedulingJdkModule, io.koraframework.config.common.mapper.ConfigValueMapperModule {
                default io.koraframework.config.common.Config config() {
                    return io.koraframework.scheduling.annotation.processor.JdkJobRefreshTest.config();
                }

                @Tag(io.koraframework.scheduling.common.SchedulingModule.class)
                default java.time.ZoneId zone(io.koraframework.config.common.Config config) {
                    return config.get("scheduling.zone") instanceof io.koraframework.config.common.ConfigValue.StringValue zone
                        ? java.time.ZoneId.of(zone.value())
                        : java.time.ZoneId.of("UTC");
                }
            }
            """, """
            @Component
            public class SomeJob {
                @io.koraframework.scheduling.jdk.annotation.%s(config = "jobs.job")
                public void run() {
                    try {
                        io.koraframework.scheduling.annotation.processor.JdkJobRefreshTest.execute();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            """.formatted(annotation));
        this.compileResult.assertSuccess();
        this.draw = loadGraphDraw("JobApplication");
        this.graph = this.draw.init();
    }

    private void refresh(Map<String, ?> newConfig) {
        config = newConfig;
        this.graph.refresh(this.draw.findNodeByType(Config.class));
    }

    private KoraJdkJob job() {
        return this.draw.getNodes().stream()
            .map(this.graph::get)
            .filter(KoraJdkJob.class::isInstance)
            .map(KoraJdkJob.class::cast)
            .findFirst()
            .orElseThrow();
    }

    private static void assertStarted() throws InterruptedException {
        assertThat(started.tryAcquire(5, TimeUnit.SECONDS)).as("execution started").isTrue();
    }

    private static void assertNotStarted() throws InterruptedException {
        assertThat(started.tryAcquire(NO_EXECUTION.toMillis(), TimeUnit.MILLISECONDS)).as("execution started").isFalse();
    }
}
