package ru.tinkoff.kora.ksp.common

import com.google.devtools.ksp.impl.KotlinSymbolProcessing
import com.google.devtools.ksp.processing.KSPJvmConfig
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.symbol.FileLocation
import com.google.devtools.ksp.symbol.KSNode
import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.common.messages.MessageRenderer
import org.jetbrains.kotlin.cli.common.messages.PrintingMessageCollector
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.jetbrains.kotlin.config.Services
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Path

class Ksp2SymbolProcessingHarness : SymbolProcessingHarness {
    override val kspMajorVersion = 2

    override fun symbolProcess(request: SymbolProcessingHarness.Request): SymbolProcessingHarness.Outcome {
        val logger = CollectingKspLogger()
        val config = KSPJvmConfig.Builder().apply {
            moduleName = "main"
            jvmTarget = "17"
            jvmDefaultMode = "all"
            languageVersion = LANGUAGE_VERSION
            apiVersion = LANGUAGE_VERSION
            processorOptions = request.processorOptions
            jdkHome = File(System.getProperty("java.home"))
            libraries = request.classpath.map { File(it) }
            sourceRoots = request.srcFiles.map { it.toFile() }
            javaSourceRoots = request.javaSrcFiles.map { it.toFile() }
            kotlinOutputDir = request.kotlinOutputDir.toFile()
            javaOutputDir = request.output("javaOutputDir").toFile()
            projectBaseDir = Path.of(".").toAbsolutePath().toFile()
            outputBaseDir = request.output("kspOutputDir").toFile()
            cachesDir = request.output("cachesDir").toFile()
            classOutputDir = request.output("classOutputDir").toFile()
            resourceOutputDir = request.output("resourceOutputDir").toFile()
        }.build()
        val exitCode = try {
            KotlinSymbolProcessing(config, request.processors, logger).execute()
        } catch (e: Throwable) {
            logger.exception(e)
            KotlinSymbolProcessing.ExitCode.PROCESSING_ERROR
        }
        return SymbolProcessingHarness.Outcome(exitCode == KotlinSymbolProcessing.ExitCode.OK && !logger.hasErrors, logger.messages)
    }

    override fun compile(files: List<Path>, classpath: List<String>, destination: Path, allWarningsAsErrors: Boolean): Pair<ExitCode, List<String>> {
        val compiler = K2JVMCompiler()
        val args = compiler.createArguments()
        args.noReflect = true
        args.noStdlib = true
        args.noJdk = false
        args.includeRuntime = false
        args.script = false
        args.disableStandardScript = true
        args.help = false
        args.allowNoSourceFiles = false
        args.expression = null
        args.destination = destination.toString()
        args.jvmTarget = "17"
        args.jvmDefaultStable = "no-compatibility"
        args.nullabilityAnnotations = arrayOf("@jakarta.annotation:strict")
        args.allWarningsAsErrors = allWarningsAsErrors
        args.jdkHome = System.getProperty("java.home")
        args.freeArgs = files.map { it.toString() }
        args.classpath = classpath.joinToString(File.pathSeparator)

        val output = ByteArrayOutputStream()
        val collector = PrintingMessageCollector(PrintStream(output, true, StandardCharsets.UTF_8), MessageRenderer.SYSTEM_INDEPENDENT_RELATIVE_PATHS, false)
        val code = compiler.exec(collector, Services.EMPTY, args)
        val messages = output.toString(StandardCharsets.UTF_8).split("\n")
        if (code == ExitCode.OK && collector.hasErrors()) {
            return ExitCode.COMPILATION_ERROR to messages
        }
        return code to messages
    }

    private class CollectingKspLogger : KSPLogger {
        val messages = mutableListOf<String>()
        var hasErrors = false

        override fun logging(message: String, symbol: KSNode?) {}

        override fun info(message: String, symbol: KSNode?) = report("info", message, symbol)

        override fun warn(message: String, symbol: KSNode?) = report("warning", message, symbol)

        override fun error(message: String, symbol: KSNode?) {
            hasErrors = true
            report("error", message, symbol)
        }

        override fun exception(e: Throwable) {
            hasErrors = true
            messages.addAll("exception: ${e.stackTraceToString()}".split("\n"))
        }

        private fun report(severity: String, message: String, symbol: KSNode?) {
            val location = when (val location = symbol?.location) {
                is FileLocation -> "${location.filePath}:${location.lineNumber}: "
                else -> ""
            }
            messages.addAll("$severity: [ksp] $location$message".split("\n"))
        }
    }

    private companion object {
        const val LANGUAGE_VERSION = "2.3"
    }
}
