package ru.tinkoff.kora.ksp.common

import com.google.devtools.ksp.processing.SymbolProcessorProvider
import org.jetbrains.kotlin.cli.common.ExitCode
import java.nio.file.Path

interface SymbolProcessingHarness {
    class Request(
        val srcFiles: List<Path>,
        val javaSrcFiles: List<Path>,
        val processorOptions: Map<String, String>,
        val processors: List<SymbolProcessorProvider>,
        val classpath: List<String>,
        val outputDir: Path,
        val kotlinOutputDir: Path,
    ) {
        fun output(name: String): Path = outputDir.resolveSibling("in-test-generated-$name")
    }

    class Outcome(val succeeded: Boolean, val messages: List<String>)

    val kspMajorVersion: Int

    fun symbolProcess(request: Request): Outcome

    fun compile(files: List<Path>, classpath: List<String>, destination: Path, allWarningsAsErrors: Boolean): Pair<ExitCode, List<String>>
}
