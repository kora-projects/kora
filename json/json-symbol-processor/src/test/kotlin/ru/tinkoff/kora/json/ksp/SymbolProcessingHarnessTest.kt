package ru.tinkoff.kora.json.ksp

import org.assertj.core.api.Assertions
import org.assertj.core.api.Assumptions
import org.jetbrains.kotlin.cli.common.ExitCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInfo
import ru.tinkoff.kora.ksp.common.AbstractSymbolProcessorTest
import ru.tinkoff.kora.ksp.common.KotlinTestCompiler
import ru.tinkoff.kora.ksp.common.SymbolProcessingHarness
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

class SymbolProcessingHarnessTest : AbstractJsonSymbolProcessorTest() {
    @Test
    fun compilationExceptionContainsTheWarning() {
        allWarningsAsErrors = true

        Assertions.assertThatThrownBy {
            compile("""
                @Json
                data class TestClass(val value: String) {
                    fun asserted(): String = value!!
                }
            """.trimIndent())
        }.hasMessageContainingAll("-Werror", "non-null assertion")
    }

    @Test
    fun warningsAsErrorsIsResetBeforeEachTest(testInfo: TestInfo) {
        allWarningsAsErrors = true

        beforeEach(testInfo)

        Assertions.assertThat(allWarningsAsErrors).isFalse()
    }

    @Test
    fun onlyRequestedProcessorsRun() {
        val source = writeSource(
            """
            @ru.tinkoff.kora.common.KoraApp
            interface TestApplication {
                @ru.tinkoff.kora.common.annotation.Root
                fun root(): String = "root"
            }

            @ru.tinkoff.kora.json.common.annotation.Json
            data class TestClass(val value: String)
            """
        )
        val providers = KotlinTestCompiler.processorProviders { it.contains("kora-app-symbol-processor") }
        Assertions.assertThat(providers).isNotEmpty()

        val result = KotlinTestCompiler.process(listOf(source), listOf(), mapOf(), providers)

        Assertions.assertThat(result.exitCode).isEqualTo(ExitCode.OK)
        val generated = Files.walk(Path.of("build/in-test-generated-kotlinOutputDir")).use { paths ->
            paths.filter { it.isRegularFile() }.map { it.name }.toList()
        }
        Assertions.assertThat(generated).contains("TestApplicationGraph.kt")
        Assertions.assertThat(generated).noneMatch { it.endsWith("_JsonReader.kt") }
    }

    @Test
    fun ksp1HarnessRequiresTheCompilerPlugin() {
        Assumptions.assumeThat(KotlinTestCompiler.kspMajorVersion).isEqualTo(1)
        val harness = ServiceLoader.load(SymbolProcessingHarness::class.java, javaClass.classLoader).single()
        val source = writeSource(
            """
            @ru.tinkoff.kora.json.common.annotation.Json
            data class TestClass(val value: String)
            """
        )
        val classpath = AbstractSymbolProcessorTest.classpath.filterNot { Regex("symbol-processing-\\d.*\\.jar").matches(Path.of(it).name) }
        val outputDir = Path.of("build/in-test-generated-ksp").toAbsolutePath()
        val kotlinOutputDir = outputDir.resolveSibling("in-test-generated-kotlinOutputDir")
        val request = SymbolProcessingHarness.Request(listOf(source), listOf(), mapOf(), KotlinTestCompiler.koraProcessorProviders(), classpath, outputDir, kotlinOutputDir)

        Assertions.assertThatThrownBy { harness.symbolProcess(request) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun writeSource(body: String): Path {
        val packageDir = Path.of("build/in-test-generated-ksp/sources", testPackage().replace('.', '/'))
        Files.createDirectories(packageDir)
        val source = packageDir.resolve("TestSources.kt")
        Files.writeString(source, "package ${testPackage()}\n\n" + body.trimIndent())
        return source
    }
}
