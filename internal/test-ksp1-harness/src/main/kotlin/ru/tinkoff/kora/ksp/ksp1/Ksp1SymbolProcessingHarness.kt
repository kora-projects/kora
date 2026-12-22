package ru.tinkoff.kora.ksp.ksp1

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
import java.nio.file.Path

class Ksp1SymbolProcessingHarness : SymbolProcessingHarness {
    override val kspMajorVersion = 1

    override fun symbolProcess(request: SymbolProcessingHarness.Request): SymbolProcessingHarness.Outcome {
        val args = arguments(request.srcFiles + request.javaSrcFiles, request.classpath, request.output("destination"))
        args.pluginClasspaths = request.classpath.filter { it.contains("symbol-processing") }.toTypedArray()
        val processorLocations = request.processors.map { File(it.javaClass.protectionDomain.codeSource.location.toURI()).absolutePath }
        val processorClasspath = request.classpath.filter { it.contains("symbol-processor") || it.contains("scheduling-ksp") || it.contains("konvert") }
        val apClasspath = (processorLocations + processorClasspath)
            .distinct()
            .joinToString(File.pathSeparator)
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
}
