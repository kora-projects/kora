package ru.tinkoff.kora.ksp.common

import com.google.devtools.ksp.processing.SymbolProcessorProvider
import org.jetbrains.kotlin.cli.common.ExitCode
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyToRecursively
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.isRegularFile
import kotlin.io.path.relativeTo

object KotlinTestCompiler {
    data class Result(val exitCode: ExitCode, val messages: List<String>, val destination: Path) {
        fun classLoader(): ClassLoader = URLClassLoader("test-cl", arrayOf(URL("file://$destination/")), Thread.currentThread().contextClassLoader)
    }

    private val harness: SymbolProcessingHarness by lazy {
        val found = ServiceLoader.load(SymbolProcessingHarness::class.java, KotlinTestCompiler::class.java.classLoader).toList()
        check(found.size <= 1) { "More than one SymbolProcessingHarness on the test classpath: ${found.map { it.javaClass.name }}" }
        val selected = found.firstOrNull() ?: Ksp2SymbolProcessingHarness()
        val expectedMajorVersion = System.getProperty("kora.ksp.majorVersion")?.toInt()
        check(expectedMajorVersion == null || expectedMajorVersion == selected.kspMajorVersion) {
            "Test lane expects KSP $expectedMajorVersion, but ${selected.javaClass.name} runs KSP ${selected.kspMajorVersion}"
        }
        selected
    }

    private val kotlinOutPath = Path.of("build/in-test-generated-ksp").toAbsolutePath()
    private val generatedSourcesDir = kotlinOutPath.resolve("sources")
    private val destination = kotlinOutPath.resolveSibling("in-test-generated-destination")
    private val kotlinOutputDir = kotlinOutPath.resolveSibling("in-test-generated-kotlinOutputDir")
    private val outputDirs = listOf("javaOutputDir", "kspOutputDir", "cachesDir", "classOutputDir", "resourceOutputDir")

    val kspMajorVersion: Int
        get() = harness.kspMajorVersion

    fun processorProviders(classpathFilter: (String) -> Boolean): List<SymbolProcessorProvider> {
        return ServiceLoader.load(SymbolProcessorProvider::class.java, Thread.currentThread().contextClassLoader)
            .stream()
            .filter { classpathFilter(it.type().protectionDomain.codeSource.location.path) }
            .map { it.get() }
            .toList()
    }

    fun koraProcessorProviders() = processorProviders { it.contains("symbol-processor") || it.contains("scheduling-ksp") || it.contains("konvert") }

    @JvmOverloads
    fun symbolProcess(
        srcFiles: List<Path>,
        javaSrcFiles: List<Path>,
        processorOptions: Map<String, String>,
        processors: List<SymbolProcessorProvider>,
        allWarningsAsErrors: Boolean = false,
    ): Result {
        val processing = process(srcFiles, javaSrcFiles, processorOptions, processors)
        if (processing.exitCode != ExitCode.OK) {
            return processing
        }
        val generatedFiles = Files.walk(kotlinOutputDir).use { paths ->
            paths.filter { it.isRegularFile() }
                .map { generatedSourcesDir.resolve(it.relativeTo(kotlinOutputDir)) }
                .toList()
        }
        val compilation = harness.compile(srcFiles + javaSrcFiles + generatedFiles, AbstractSymbolProcessorTest.classpath, destination, allWarningsAsErrors)
        return Result(compilation.first, processing.messages + compilation.second, destination)
    }

    @OptIn(ExperimentalPathApi::class)
    fun process(
        srcFiles: List<Path>,
        javaSrcFiles: List<Path>,
        processorOptions: Map<String, String>,
        processors: List<SymbolProcessorProvider>,
    ): Result {
        require(processors.isNotEmpty()) { "No SymbolProcessorProvider found for the test compilation" }
        destination.deleteRecursively()
        kotlinOutputDir.deleteRecursively()
        for (dir in outputDirs) {
            kotlinOutPath.resolveSibling("in-test-generated-$dir").deleteRecursively()
        }
        kotlinOutputDir.createDirectories()
        val request = SymbolProcessingHarness.Request(srcFiles, javaSrcFiles, processorOptions, processors, AbstractSymbolProcessorTest.classpath, kotlinOutPath, kotlinOutputDir)
        val outcome = harness.symbolProcess(request)
        generatedSourcesDir.createDirectories()
        kotlinOutputDir.copyToRecursively(generatedSourcesDir, followLinks = false, overwrite = true)
        val exitCode = if (outcome.succeeded) ExitCode.OK else ExitCode.COMPILATION_ERROR
        return Result(exitCode, outcome.messages, destination)
    }
}
