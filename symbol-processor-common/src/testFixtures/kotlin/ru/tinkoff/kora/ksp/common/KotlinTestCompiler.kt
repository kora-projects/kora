package ru.tinkoff.kora.ksp.common

import com.google.devtools.ksp.impl.KotlinSymbolProcessing
import com.google.devtools.ksp.processing.KSPJvmConfig
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.SymbolProcessorProvider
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
import java.net.URL
import java.net.URLClassLoader
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.ServiceLoader
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyToRecursively
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.isRegularFile
import kotlin.io.path.relativeTo
import kotlin.io.path.walk

object KotlinTestCompiler {
    data class Result(val exitCode: ExitCode, val messages: List<String>, val destination: Path) {
        fun classLoader(): ClassLoader = URLClassLoader("test-cl", arrayOf(URL("file://$destination/")), Thread.currentThread().contextClassLoader)
    }

    private val kotlinOutPath = Path.of("build/in-test-generated-ksp").toAbsolutePath()
    private val generatedSourcesDir = kotlinOutPath.resolve("sources")
    private val destination = kotlinOutPath.resolveSibling("in-test-generated-destination")
    private val kotlinOutputDir = kotlinOutPath.resolveSibling("in-test-generated-kotlinOutputDir")

    fun processorProviders(classpathFilter: (String) -> Boolean): List<SymbolProcessorProvider> {
        return ServiceLoader.load(SymbolProcessorProvider::class.java, Thread.currentThread().contextClassLoader)
            .stream()
            .filter { classpathFilter(it.type().protectionDomain.codeSource.location.path) }
            .map { it.get() }
            .toList()
    }

    fun koraProcessorProviders() = processorProviders { it.contains("symbol-processor") || it.contains("scheduling-ksp") || it.contains("konvert") }

    fun symbolProcess(
        srcFiles: List<Path>,
        javaSrcFiles: List<Path>,
        processorOptions: Map<String, String>,
        processors: List<SymbolProcessorProvider>,
    ): Result {
        val processing = process(srcFiles, javaSrcFiles, processorOptions, processors)
        if (processing.exitCode != ExitCode.OK) {
            return processing
        }
        val generatedFiles = kotlinOutputDir.walk()
            .filter { it.isRegularFile() }
            .map { generatedSourcesDir.resolve(it.relativeTo(kotlinOutputDir)) }
            .toList()
        val compilation = compile(srcFiles + javaSrcFiles + generatedFiles)
        return Result(compilation.first, processing.messages + compilation.second, destination)
    }

    @OptIn(ExperimentalPathApi::class)
    fun process(
        srcFiles: List<Path>,
        javaSrcFiles: List<Path>,
        processorOptions: Map<String, String>,
        processors: List<SymbolProcessorProvider>,
    ): Result {
        destination.deleteRecursively()
        kotlinOutputDir.deleteRecursively()
        kotlinOutputDir.createDirectories()
        val logger = CollectingKspLogger()
        val config = KSPJvmConfig.Builder().apply {
            moduleName = "main"
            jvmTarget = "17"
            jvmDefaultMode = "all"
            languageVersion = LANGUAGE_VERSION
            apiVersion = LANGUAGE_VERSION
            this.processorOptions = processorOptions
            jdkHome = File(System.getProperty("java.home"))
            libraries = AbstractSymbolProcessorTest.classpath.map { File(it) }
            sourceRoots = srcFiles.map { it.toFile() }
            javaSourceRoots = javaSrcFiles.map { it.toFile() }
            kotlinOutputDir = this@KotlinTestCompiler.kotlinOutputDir.toFile()
            javaOutputDir = kotlinOutPath.resolveSibling("in-test-generated-javaOutputDir").toFile()
            projectBaseDir = Path.of(".").toAbsolutePath().toFile()
            outputBaseDir = kotlinOutPath.resolveSibling("in-test-generated-kspOutputDir").toFile()
            cachesDir = kotlinOutPath.resolveSibling("in-test-generated-cachesDir").toFile()
            classOutputDir = kotlinOutPath.resolveSibling("in-test-generated-classOutputDir").toFile()
            resourceOutputDir = kotlinOutPath.resolveSibling("in-test-generated-resourceOutputDir").toFile()
        }.build()
        val kspExitCode = try {
            KotlinSymbolProcessing(config, processors, logger).execute()
        } catch (e: Throwable) {
            logger.exception(e)
            KotlinSymbolProcessing.ExitCode.PROCESSING_ERROR
        }
        generatedSourcesDir.createDirectories()
        kotlinOutputDir.copyToRecursively(generatedSourcesDir, followLinks = false, overwrite = true)
        val exitCode = if (kspExitCode != KotlinSymbolProcessing.ExitCode.OK || logger.hasErrors) ExitCode.COMPILATION_ERROR else ExitCode.OK
        return Result(exitCode, logger.messages, destination)
    }

    private fun compile(files: List<Path>): Pair<ExitCode, List<String>> {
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
        args.jdkHome = System.getProperty("java.home")
        args.freeArgs = files.map { it.toString() }
        args.classpath = AbstractSymbolProcessorTest.classpath.joinToString(File.pathSeparator)

        val output = ByteArrayOutputStream()
        val collector = PrintingMessageCollector(PrintStream(output, true, StandardCharsets.UTF_8), MessageRenderer.SYSTEM_INDEPENDENT_RELATIVE_PATHS, false)
        val code = compiler.exec(collector, Services.EMPTY, args)
        val messages = output.toString(StandardCharsets.UTF_8).split("\n")
        if (code == ExitCode.OK && collector.hasErrors()) {
            return ExitCode.COMPILATION_ERROR to messages
        }
        return code to messages
    }

    private const val LANGUAGE_VERSION = "2.3"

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
}
