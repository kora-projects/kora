package ru.tinkoff.kora.ksp.ksp1

import com.google.devtools.ksp.processing.SymbolProcessorProvider
import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.common.arguments.K2JVMCompilerArguments
import org.jetbrains.kotlin.cli.common.messages.MessageRenderer
import org.jetbrains.kotlin.cli.common.messages.PrintingMessageCollector
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.jetbrains.kotlin.config.Services
import ru.tinkoff.kora.ksp.common.SymbolProcessingHarness
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class Ksp1SymbolProcessingHarness : SymbolProcessingHarness {
    override val kspMajorVersion = 1

    override fun symbolProcess(request: SymbolProcessingHarness.Request): SymbolProcessingHarness.Outcome {
        val args = arguments(request.srcFiles + request.javaSrcFiles, request.classpath, request.output("destination"))
        val pluginClasspaths = request.classpath.filter { KSP1_PLUGIN_JAR.matches(File(it).name) }
        require(pluginClasspaths.isNotEmpty()) { "KSP1 symbol-processing plugin is not on the test classpath" }
        args.pluginClasspaths = pluginClasspaths.toTypedArray()
        val apClasspath = processorServices(request)
        val ksp = "plugin:com.google.devtools.ksp.symbol-processing:"
        args.pluginOptions = arrayOf(
            ksp + "kotlinOutputDir=" + request.kotlinOutputDir,
            ksp + "kspOutputDir=" + request.output("kspOutputDir"),
            ksp + "classOutputDir=" + request.output("classOutputDir"),
            ksp + "incremental=false",
            ksp + "javaOutputDir=" + request.output("javaOutputDir"),
            ksp + "projectBaseDir=" + Path.of(".").toAbsolutePath(),
            ksp + "resourceOutputDir=" + request.output("resourceOutputDir"),
            ksp + "cachesDir=" + request.output("cachesDir"),
            ksp + "apclasspath=" + apClasspath,
        ) + request.processorOptions.map { (key, value) -> "${ksp}apoption=$key=$value" }
        val (code, messages) = exec(args)
        return SymbolProcessingHarness.Outcome(code == ExitCode.OK, messages)
    }

    override fun compile(files: List<Path>, classpath: List<String>, destination: Path, allWarningsAsErrors: Boolean): Pair<ExitCode, List<String>> {
        val args = arguments(files, classpath, destination)
        args.allWarningsAsErrors = allWarningsAsErrors
        return exec(args)
    }

    private fun processorServices(request: SymbolProcessingHarness.Request): String {
        val servicesRoot = request.output("processorServices")
        val servicesFile = servicesRoot.resolve("META-INF/services").resolve(SymbolProcessorProvider::class.java.name)
        Files.createDirectories(servicesFile.parent)
        Files.writeString(servicesFile, request.processors.joinToString("\n") { it.javaClass.name })
        return servicesRoot.toString()
    }

    private fun arguments(files: List<Path>, classpath: List<String>, destination: Path): K2JVMCompilerArguments {
        val args = K2JVMCompilerArguments()
        args.noReflect = true
        args.noStdlib = true
        args.noJdk = false
        args.includeRuntime = false
        args.script = false
        args.disableStandardScript = true
        args.help = false
        args.allowNoSourceFiles = true
        args.expression = null
        args.destination = destination.toString()
        args.jvmTarget = "17"
        args.jvmDefault = "all"
        args.jdkHome = System.getProperty("java.home")
        args.freeArgs = files.map { it.toString() }
        args.classpath = classpath.joinToString(File.pathSeparator)
        return args
    }

    private fun exec(args: K2JVMCompilerArguments): Pair<ExitCode, List<String>> {
        val output = ByteArrayOutputStream()
        val collector = PrintingMessageCollector(PrintStream(output, true, StandardCharsets.UTF_8), MessageRenderer.SYSTEM_INDEPENDENT_RELATIVE_PATHS, false)
        val code = K2JVMCompiler().exec(collector, Services.EMPTY, args)
        val messages = output.toString(StandardCharsets.UTF_8).split("\n")
        if (code == ExitCode.OK && collector.hasErrors()) {
            return ExitCode.COMPILATION_ERROR to messages
        }
        return code to messages
    }

    private companion object {
        val KSP1_PLUGIN_JAR = Regex("symbol-processing-\\d[^/]*\\.jar")
    }
}
