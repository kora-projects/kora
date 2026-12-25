package ru.tinkoff.kora.soap.client.symbol.processor

import org.jetbrains.kotlin.cli.common.ExitCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.tinkoff.kora.ksp.common.KotlinTestCompiler
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

class WebServiceClientSymbolProcessorTest {

    @Test
    fun testGenerate() {
        compileKotlin("build/generated/wsdl-jakarta-simple-service/")
        compileKotlin("build/generated/wsdl-javax-simple-service/")
        compileKotlin("build/generated/wsdl-jakarta-service-with-multipart-response/")
        compileKotlin("build/generated/wsdl-javax-service-with-multipart-response/")
        compileKotlin("build/generated/wsdl-jakarta-service-with-rpc/")
        compileKotlin("build/generated/wsdl-javax-service-with-rpc/")
    }

    private fun compileKotlin(targetDir: String) {
        val javaFiles = Files.walk(Paths.get(targetDir).toAbsolutePath()).use { paths ->
            paths.filter { it.isRegularFile() && it.name.endsWith(".java") }.toList()
        }
        val emptyFile = Path.of("build/tmp/empty.kt")
        Files.createDirectories(emptyFile.parent)
        Files.writeString(emptyFile, "fun test() { }", StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.CREATE)
        val result = KotlinTestCompiler.process(listOf(emptyFile), javaFiles, mapOf(), listOf(WebServiceClientSymbolProcessorProvider()))
        if (result.exitCode != ExitCode.OK) {
            throw RuntimeException(result.messages.joinToString("\n"))
        }
        println(result.messages.joinToString("\n"))
        val generatedClients = Files.walk(Path.of("build/in-test-generated-kotlinOutputDir").toAbsolutePath()).use { paths ->
            paths.filter { it.isRegularFile() && it.name.endsWith("_SoapClientImpl.kt") }.toList()
        }
        assertThat(generatedClients).isNotEmpty()
    }

}
