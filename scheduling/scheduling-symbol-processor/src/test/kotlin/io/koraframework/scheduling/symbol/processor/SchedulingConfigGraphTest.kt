package io.koraframework.scheduling.symbol.processor

import io.koraframework.application.graph.ApplicationGraphDraw
import io.koraframework.config.common.exception.ConfigValueException
import io.koraframework.config.ksp.processor.ConfigParserSymbolProcessorProvider
import io.koraframework.kora.app.ksp.KoraAppProcessorProvider
import io.koraframework.ksp.common.AbstractSymbolProcessorTest
import io.koraframework.ksp.common.GraphUtil.toGraphDraw
import java.time.Duration
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class SchedulingConfigGraphTest : AbstractSymbolProcessorTest() {

    @ParameterizedTest
    @CsvSource(
        "jdk.annotation.ScheduleJdkAtFixedRate, period",
        "jdk.annotation.ScheduleJdkWithFixedDelay, delay",
        "jdk.annotation.ScheduleJdkOnce, delay",
        "db.scheduler.annotation.ScheduleDbWithFixedDelay, delay",
        "db.scheduler.annotation.ScheduleDbOnce, delay",
    )
    fun requiredIntervalIsTakenFromConfig(annotation: String, parameter: String) {
        val draw = jobConfigDraw(annotation, """mapOf("$parameter" to "5s")""")
        val config = draw.init().get(draw.findNodeByType(loadClass("\$SomeJob_run_Config")))

        assertThat(config.javaClass.getMethod(parameter).invoke(config)).isEqualTo(Duration.ofSeconds(5))
    }

    @ParameterizedTest
    @CsvSource(
        "jdk.annotation.ScheduleJdkAtFixedRate, period",
        "jdk.annotation.ScheduleJdkWithFixedDelay, delay",
        "jdk.annotation.ScheduleJdkOnce, delay",
        "db.scheduler.annotation.ScheduleDbWithFixedDelay, delay",
        "db.scheduler.annotation.ScheduleDbOnce, delay",
    )
    fun missingRequiredIntervalFailsGraph(annotation: String, parameter: String) {
        val draw = jobConfigDraw(annotation, """mapOf("enabled" to "true")""")

        assertThatThrownBy { draw.init() }
            .isInstanceOf(ConfigValueException::class.java)
            .hasMessageContaining("got null after parsing at path: 'ROOT.jobs.job.$parameter'")
    }

    private fun jobConfigDraw(annotation: String, config: String): ApplicationGraphDraw {
        compile0(
            listOf(KoraAppProcessorProvider(), SchedulingSymbolProcessorProvider(), ConfigParserSymbolProcessorProvider()),
            """
            @KoraApp
            interface JobApplication : io.koraframework.scheduling.jdk.SchedulingJdkModule, io.koraframework.scheduling.db.scheduler.DbSchedulerModule, io.koraframework.config.common.mapper.ConfigValueMapperModule {
              fun config(): io.koraframework.config.common.Config =
                io.koraframework.config.common.util.ConfigMappingUtils.fromMap(mapOf("jobs" to mapOf("job" to $config)))
              fun dataSource(): javax.sql.DataSource = TODO()
            }
            """.trimIndent(),
            """
            @Component
            class SomeJob {
              @io.koraframework.scheduling.$annotation(config = "jobs.job")
              fun run() {}
            }
            """.trimIndent()
        ).assertSuccess()
        val draw = loadClass("JobApplicationGraph").toGraphDraw()
        return draw.subgraph(listOf(), listOf(draw.findNodeByType(loadClass("\$SomeJob_run_Config"))))
    }
}
