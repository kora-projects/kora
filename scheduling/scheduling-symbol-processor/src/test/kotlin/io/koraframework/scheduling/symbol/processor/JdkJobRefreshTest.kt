package io.koraframework.scheduling.symbol.processor

import io.koraframework.application.graph.ApplicationGraphDraw
import io.koraframework.application.graph.InitializedGraph
import io.koraframework.config.common.Config
import io.koraframework.config.common.util.ConfigMappingUtils
import io.koraframework.config.ksp.processor.ConfigParserSymbolProcessorProvider
import io.koraframework.kora.app.ksp.KoraAppProcessorProvider
import io.koraframework.ksp.common.AbstractSymbolProcessorTest
import io.koraframework.ksp.common.GraphUtil.toGraphDraw
import io.koraframework.scheduling.jdk.job.KoraJdkJob
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@Timeout(60)
class JdkJobRefreshTest : AbstractSymbolProcessorTest() {

    companion object {
        @Volatile
        private var config = mapOf<String, Any>()

        @Volatile
        private var started = Semaphore(0)

        @Volatile
        private var finish = Semaphore(0)
        private val running = AtomicInteger()
        private val maxRunning = AtomicInteger()

        fun config(): Config = ConfigMappingUtils.fromMap(config)

        fun execute() {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max)
            started.release()
            try {
                finish.acquire()
            } finally {
                running.decrementAndGet()
            }
        }
    }

    private lateinit var draw: ApplicationGraphDraw
    private var graph: InitializedGraph? = null

    @BeforeEach
    fun reset() {
        started = Semaphore(0)
        finish = Semaphore(0)
        running.set(0)
        maxRunning.set(0)
    }

    @AfterEach
    fun release() {
        finish.release(1000)
        graph?.release()
    }

    @ParameterizedTest
    @CsvSource(
        "ScheduleJdkWithFixedDelay, delay,  20ms,        30ms",
        "ScheduleJdkAtFixedRate,    period, 20ms,        30ms",
        "ScheduleJdkOnce,           delay,  1ms,         2ms",
        "ScheduleJdkWithCron,       cron,   * * * * * *, */1 * * * * *",
    )
    fun changedSettingsDoNotRecreateRunningJob(annotation: String, key: String, before: String, after: String) {
        start(annotation, mapOf(key to before))
        assertStarted()
        val job = job()

        refresh(mapOf("jobs" to mapOf("job" to mapOf(key to after))))

        assertNotStarted()
        finish.release()
        if (annotation == "ScheduleJdkOnce") assertNotStarted() else assertStarted()
        assertThat(maxRunning).hasValue(1)
        assertThat(job()).isSameAs(job)
    }

    @ParameterizedTest
    @CsvSource("jdk", "telemetry", "zone")
    fun changedSchedulerSettingsDoNotRecreateRunningJob(section: String) {
        val settings = mapOf("cron" to "* * * * * *")
        start("ScheduleJdkWithCron", settings)
        assertStarted()
        val job = job()

        val scheduling = when (section) {
            "jdk" -> mapOf("jdk" to mapOf("shutdownWait" to "10s"))
            "telemetry" -> mapOf("telemetry" to mapOf("logging" to mapOf("enabled" to "true")))
            else -> mapOf("zone" to "Asia/Tokyo")
        }
        refresh(mapOf("jobs" to mapOf("job" to settings), "scheduling" to scheduling))

        assertNotStarted()
        finish.release()
        assertStarted()
        assertThat(maxRunning).hasValue(1)
        assertThat(job()).isSameAs(job)
    }

    @ParameterizedTest
    @CsvSource(
        "ScheduleJdkWithFixedDelay, delay,  20ms,        0ms,     delay",
        "ScheduleJdkAtFixedRate,    period, 20ms,        0ms,     period",
        "ScheduleJdkWithCron,       cron,   * * * * * *, L * * *, Invalid CRON expression 'L * * *'",
    )
    fun invalidSettingsFailRefreshAndKeepSchedule(annotation: String, key: String, valid: String, invalid: String, message: String) {
        start(annotation, mapOf(key to valid))
        assertStarted()
        val job = job()

        assertThatThrownBy { refresh(mapOf("jobs" to mapOf("job" to mapOf(key to invalid)))) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining(message)

        assertThat(job()).isSameAs(job)
        finish.release()
        assertStarted()
    }

    private fun start(annotation: String, settings: Map<String, String>) {
        config = mapOf("jobs" to mapOf("job" to settings))
        allWarningsAsErrors = true
        compile0(
            listOf(KoraAppProcessorProvider(), SchedulingSymbolProcessorProvider(), ConfigParserSymbolProcessorProvider()),
            """
            @KoraApp
            interface JobApplication : io.koraframework.scheduling.jdk.SchedulingJdkModule, io.koraframework.config.common.mapper.ConfigValueMapperModule {
              fun config(): io.koraframework.config.common.Config = io.koraframework.scheduling.symbol.processor.JdkJobRefreshTest.config()

              @Tag(io.koraframework.scheduling.common.SchedulingModule::class)
              fun zone(config: io.koraframework.config.common.Config): java.time.ZoneId {
                val zone = config.get("scheduling.zone")
                return java.time.ZoneId.of(if (zone is io.koraframework.config.common.ConfigValue.StringValue) zone.value() else "UTC")
              }
            }
            """.trimIndent(),
            """
            @Component
            class SomeJob {
              @io.koraframework.scheduling.jdk.annotation.$annotation(config = "jobs.job")
              fun run() = io.koraframework.scheduling.symbol.processor.JdkJobRefreshTest.execute()
            }
            """.trimIndent()
        ).assertSuccess()
        draw = loadClass("JobApplicationGraph").toGraphDraw()
        graph = draw.init()
    }

    private fun refresh(newConfig: Map<String, Any>) {
        config = newConfig
        graph!!.refresh(draw.findNodeByType(Config::class.java))
    }

    private fun job() = draw.nodes.map { graph!!.get(it) }.filterIsInstance<KoraJdkJob>().single()

    private fun assertStarted() {
        assertThat(started.tryAcquire(5, TimeUnit.SECONDS)).`as`("execution started").isTrue()
    }

    private fun assertNotStarted() {
        assertThat(started.tryAcquire(1500, TimeUnit.MILLISECONDS)).`as`("execution started").isFalse()
    }
}
