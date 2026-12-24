package ru.tinkoff.kora.scheduling.ksp

import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.squareup.kotlinpoet.asClassName
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.quartz.DisallowConcurrentExecution
import ru.tinkoff.kora.ksp.common.AbstractSymbolProcessorTest
import ru.tinkoff.kora.ksp.common.symbolProcess
import ru.tinkoff.kora.scheduling.ksp.controller.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KClass

internal class SchedulingKspTest : AbstractSymbolProcessorTest() {
    @Test
    fun testJdkInitialDelayWithoutConfig() {
        val result = compile0(listOf(SchedulingKspProvider()), """
            import java.time.temporal.ChronoUnit
            import ru.tinkoff.kora.scheduling.jdk.annotation.ScheduleAtFixedRate
            import ru.tinkoff.kora.scheduling.jdk.annotation.ScheduleWithFixedDelay

            class TestClass {
                @ScheduleAtFixedRate(initialDelay = 20, period = 180, unit = ChronoUnit.SECONDS)
                fun fixedRate() {}

                @ScheduleWithFixedDelay(initialDelay = 30, delay = 240, unit = ChronoUnit.SECONDS)
                fun fixedDelay() {}
            }
        """.trimIndent())
        result.assertSuccess()

        val packagePath = testPackage().replace('.', '/')
        val source = Files.readString(Path.of("build/in-test-generated-ksp/sources", packagePath, "\$TestClass_SchedulingModule.kt"))
        Assertions.assertThat(source).contains(
            "val initialDelay = Duration.of(20,",
            "val period = Duration.of(180,",
            "val initialDelay = Duration.of(30,",
            "val delay = Duration.of(240,"
        )
    }

    @Test
    internal fun testScheduledJdkAtFixedDelayTest() {
        process(ScheduledJdkAtFixedDelayTest::class)
    }

    @Test
    internal fun testScheduledJdkAtFixedRateTest() {
        process(ScheduledJdkAtFixedRateTest::class)
    }

    @Test
    internal fun testScheduledJdkOnceTest() {
        process(ScheduledJdkOnceTest::class)
    }

    @Test
    internal fun testScheduledWithCron() {
        process(ScheduledWithCron::class)
    }

    @Test
    internal fun testScheduledWithTrigger() {
        process(ScheduledWithTrigger::class)
    }

    private fun <T : Any> process(type: KClass<T>) {
        val cl = symbolProcess(type)

        val module = cl.loadClass(type.asClassName().packageName + ".$" + type.simpleName + "_SchedulingModule")
    }


    @Test
    fun testDisallowConcurrentExecutionOnClass() {
        val cr = compile0(
            listOf<SymbolProcessorProvider>(SchedulingKspProvider()), """
            @org.quartz.DisallowConcurrentExecution
            class TestClass {
                @ru.tinkoff.kora.scheduling.quartz.ScheduleWithTrigger(Tag(TestClass::class))
                fun job() {}
            }
            
            """.trimIndent()
        )
        cr.assertSuccess()
        val clazz = cr.loadClass("\$TestClass_job_Job")
        Assertions.assertThat(clazz).hasAnnotation(DisallowConcurrentExecution::class.java)
    }

    @Test
    fun testDisallowConcurrentExecutionOnMethod() {
        val cr = compile0(
            listOf<SymbolProcessorProvider>(SchedulingKspProvider()), """
            class TestClass {
                @ru.tinkoff.kora.scheduling.quartz.ScheduleWithTrigger(Tag(TestClass::class))
                @ru.tinkoff.kora.scheduling.quartz.DisallowConcurrentExecution
                fun job() {}
            }
            
            """.trimIndent()
        )
        cr.assertSuccess()
        val clazz = cr.loadClass("\$TestClass_job_Job")
        Assertions.assertThat(clazz).hasAnnotation(DisallowConcurrentExecution::class.java)
    }

}
