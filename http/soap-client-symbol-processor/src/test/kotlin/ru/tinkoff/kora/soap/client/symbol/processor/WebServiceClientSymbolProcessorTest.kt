package ru.tinkoff.kora.soap.client.symbol.processor

import org.jetbrains.kotlin.cli.common.ExitCode
import org.junit.jupiter.api.Test
import ru.tinkoff.kora.ksp.common.KotlinTestCompiler
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.walk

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
        val javaFiles = Paths.get(targetDir).toAbsolutePath()
            .walk()
            .filter { it.isRegularFile() && it.name.endsWith(".java") }
            .toList()
        val emptyFile = Path.of("build/tmp/empty.kt")
        Files.createDirectories(emptyFile.parent)
        Files.writeString(emptyFile, "fun test() { }", StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.CREATE)
        val processors = KotlinTestCompiler.processorProviders { it.contains("symbol-processor") && (it.endsWith(".jar") || it.endsWith("main/")) }
        val result = KotlinTestCompiler.process(listOf(emptyFile), javaFiles, mapOf(), processors)
        if (result.exitCode != ExitCode.OK) {
            throw RuntimeException(result.messages.joinToString("\n"))
        }
        println(result.messages.joinToString("\n"))
    }

}
