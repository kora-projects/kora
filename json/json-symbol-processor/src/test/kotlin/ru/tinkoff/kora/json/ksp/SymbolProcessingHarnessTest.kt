package ru.tinkoff.kora.json.ksp

import org.assertj.core.api.Assertions
import org.jetbrains.kotlin.cli.common.ExitCode
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import ru.tinkoff.kora.ksp.common.KotlinTestCompiler
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class SymbolProcessingHarnessTest : AbstractJsonSymbolProcessorTest() {
    @Test
    @Order(1)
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
    @Order(2)
    fun warningsAsErrorsIsResetBeforeEachTest() {
        Assertions.assertThat(allWarningsAsErrors).isFalse()
    }

    @Test
    @Order(3)
    fun onlyRequestedProcessorsRun() {
        val packageDir = Path.of("build/in-test-generated-ksp/sources", testPackage().replace('.', '/'))
        Files.createDirectories(packageDir)
        val source = packageDir.resolve("TestClass.kt")
        Files.writeString(
            source,
            """
            package ${testPackage()}

            @ru.tinkoff.kora.json.common.annotation.Json
            data class TestClass(val value: String)
            """.trimIndent()
        )
        val providers = KotlinTestCompiler.processorProviders { it.contains("kora-app-symbol-processor") }
        Assertions.assertThat(providers).isNotEmpty()

        val result = KotlinTestCompiler.process(listOf(source), listOf(), mapOf(), providers)

        Assertions.assertThat(result.exitCode).isEqualTo(ExitCode.OK)
        val generated = Files.walk(Path.of("build/in-test-generated-kotlinOutputDir")).use { paths ->
            paths.filter { it.isRegularFile() }.map { it.name }.toList()
        }
        Assertions.assertThat(generated).noneMatch { it.endsWith("_JsonReader.kt") }
    }
}
