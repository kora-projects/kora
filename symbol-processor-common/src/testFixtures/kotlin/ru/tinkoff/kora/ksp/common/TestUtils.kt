package ru.tinkoff.kora.ksp.common

import com.google.devtools.ksp.processing.SymbolProcessorProvider
import org.jetbrains.kotlin.cli.common.ExitCode
import ru.tinkoff.kora.ksp.common.AbstractSymbolProcessorTest.ProcessorOptions
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.reflect.KClass
import kotlin.reflect.KType

@Deprecated(replaceWith = ReplaceWith("ru.tinkoff.kora.ksp.common.AbstractSymbolProcessorTest"), message = "")
object TestUtils {

    fun testKoraExtension(targetClasses: Array<KType>, vararg requiredDependencies: KType): ClassLoader? {
        var template: String = """
        package test;
                    
        @ru.tinkoff.kora.common.KoraApp
        public interface TestApp {
            @ru.tinkoff.kora.common.annotation.Root
            fun someLifecycle({targets}) = Any()
    """.trimIndent()
        for (i in requiredDependencies.indices) {
            template += """  fun component$i() : ${requiredDependencies[i]} { return null!!; }
"""
        }
        template += "\n}"
        val sb = StringBuilder()
        for (i in targetClasses.indices) {
            if (i > 0) {
                sb.append(",\n  ")
            }
            sb.append("param").append(i).append(": ").append(targetClasses[i].toString())
        }
        val targets = sb.toString()
        val content = template.replace("\\{targets}".toRegex(), targets)
        val path = Path.of("build/in-test-generated/extension-test-dir/test/TestApp.kt")
        Files.deleteIfExists(path)
        Files.createDirectories(path.parent)
        Files.writeString(path, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE)
        val koraAppProcessor = Class.forName("ru.tinkoff.kora.kora.app.ksp.KoraAppProcessorProvider").getConstructor().newInstance() as SymbolProcessorProvider
        return symbolProcessFiles(listOf(path.toString()))
    }
}

fun symbolProcess(targetClasses: List<KClass<*>>, vararg annotationProcessorProviders: SymbolProcessorProvider): ClassLoader {
    return symbolProcess(targetClasses)
}

fun symbolProcess(targetClass: KClass<*>, vararg annotationProcessorProviders: SymbolProcessorProvider): ClassLoader {
    return symbolProcess(listOf(targetClass))
}

fun symbolProcessJava(targetClass: Class<*>, vararg annotationProcessorProviders: SymbolProcessorProvider): ClassLoader {
    return symbolProcessJava(listOf(targetClass))
}

fun symbolProcess(targetClass: KClass<*>, processorOptions: List<ProcessorOptions>): ClassLoader {
    return symbolProcess(listOf(targetClass), processorOptions)
}

fun symbolProcessJava(targetClasses: List<Class<*>>): ClassLoader {
    val srcFilesPath = targetClasses.map { targetClass ->
        Path.of("src/test/java/" + targetClass.canonicalName.replace(".", "/") + ".java").toAbsolutePath().toString()
    }
    return symbolProcessFiles(srcFilesPath)
}

fun symbolProcess(targetClasses: List<KClass<*>>): ClassLoader {
    val srcFilesPath = targetClasses.map { targetClass ->
        "src/test/kotlin/" + targetClass.qualifiedName!!.replace(".", "/") + ".kt"
    }
    return symbolProcessFiles(srcFilesPath)
}

fun symbolProcess(targetClasses: List<KClass<*>>, processorOptions: List<ProcessorOptions>): ClassLoader {
    val srcFilesPath = targetClasses.map { targetClass ->
        "src/test/kotlin/" + targetClass.qualifiedName!!.replace(".", "/") + ".kt"
    }
    return symbolProcessFiles(srcFilesPath, processorOptions)
}

fun symbolProcessFiles(srcFiles: List<String>): ClassLoader {
    return symbolProcessFiles(srcFiles, listOf())
}

fun symbolProcessFiles(srcFiles: List<String>, processorOptions: List<ProcessorOptions>): ClassLoader {
    val result = KotlinTestCompiler.symbolProcess(
        srcFiles.filter { it.endsWith(".kt") }.map { Path.of(it) },
        srcFiles.filter { it.endsWith(".java") }.map { Path.of(it) },
        processorOptions.toKspOptions(),
        KotlinTestCompiler.koraProcessorProviders(),
    )
    if (result.exitCode != ExitCode.OK) {
        throw CompilationErrorException(result.messages)
    }
    return result.classLoader()
}

fun List<ProcessorOptions>.toKspOptions() = this.associate { it.value.substringBefore('=') to it.value.substringAfter('=') }

data class CompilationErrorException(val messages: List<String>) : Exception(messages.joinToString("\n"))
