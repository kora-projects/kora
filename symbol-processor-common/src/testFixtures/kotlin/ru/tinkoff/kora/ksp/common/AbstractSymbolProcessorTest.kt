package ru.tinkoff.kora.ksp.common

import com.google.devtools.ksp.processing.SymbolProcessorProvider
import io.github.classgraph.ClassGraph
import kotlinx.coroutines.runBlocking
import org.intellij.lang.annotations.Language
import org.jetbrains.kotlin.cli.common.ExitCode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInfo
import org.junit.jupiter.api.TestInstance
import reactor.core.publisher.Mono
import ru.tinkoff.kora.common.Context
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.util.*
import java.util.concurrent.Future
import kotlin.reflect.KClass
import kotlin.reflect.full.callSuspend
import kotlin.reflect.full.memberFunctions

@TestInstance(TestInstance.Lifecycle.PER_METHOD)
abstract class AbstractSymbolProcessorTest {

    enum class ProcessorOptions(val value: String) {
        SUBMODULE_GENERATION("kora.app.submodule.enabled=true")
    }

    protected lateinit var testInfo: TestInfo
    protected lateinit var compileResult: CompileResult
    protected var allWarningsAsErrors = false

    @BeforeEach
    fun beforeEach(testInfo: TestInfo) {
        this.testInfo = testInfo
        this.allWarningsAsErrors = false
        val testClass: Class<*> = this.testInfo.getTestClass().get()
        val testMethod: Method = this.testInfo.getTestMethod().get()
        val sources = Paths.get(".", "build", "in-test-generated-ksp", "sources")
        val path = sources
            .resolve(testClass.getPackage().name.replace('.', '/'))
            .resolve("packageFor" + testClass.simpleName)
            .resolve(testMethod.name)
        path.toFile().deleteRecursively()
        Files.createDirectories(path)
    }

    @AfterEach
    fun afterEach() {
        if (this::compileResult.isInitialized && this.compileResult.exitCode == ExitCode.OK) {
            compileResult.classLoader.let { if (it is AutoCloseable) it.close() }
        }
    }

    protected fun loadClass(className: String) = this.compileResult.loadClass(className)

    protected fun testPackage(): String {
        val testClass: Class<*> = testInfo.testClass.get()
        val testMethod: Method = testInfo.testMethod.get()
        return testClass.packageName + ".packageFor" + testClass.simpleName + "." + testMethod.name
    }

    protected open fun commonImports(): String {
        return """
            import ru.tinkoff.kora.common.annotation.*;
            import ru.tinkoff.kora.common.*;
            import jakarta.annotation.Nullable;
            
            """.trimIndent()
    }

    @Deprecated("k2 will require to pass processors", replaceWith = ReplaceWith("compile0(processors, sources)"))
    protected fun compile0(@Language("kotlin") vararg sources: String): CompileResult {
        return compile0(listOf(), *sources)
    }

    // processors will be used in k2
    protected fun compile0(processors: List<SymbolProcessorProvider>, @Language("kotlin") vararg sources: String): CompileResult {
        val testPackage = testPackage()
        val testClass: Class<*> = testInfo.testClass.get()
        val testMethod: Method = testInfo.testMethod.get()
        val commonImports = commonImports()
        val sourceList: List<String> =
            Arrays.stream(sources).map { s: String -> "package %s;\n%s\n/**\n* @see %s.%s \n*/\n".format(testPackage, commonImports, testClass.canonicalName, testMethod.name) + s }
                .map { s ->
                    val firstClass = s.indexOf("class ") to "class ".length
                    val firstInterface = s.indexOf("interface ") to "interface ".length
                    val classNameLocation = sequenceOf(firstClass, firstInterface)
                        .filter { it.first >= 0 }
                        .map { it.first + it.second }
                        .flatMap {
                            sequenceOf(
                                s.indexOf("\n", it + 1),
                                s.indexOf(" ", it + 1),
                                s.indexOf("(", it + 1),
                                s.indexOf("{", it + 1),
                                s.indexOf(":", it + 1),
                            )
                                .map { it1 -> it to it1 }
                        }
                        .filter { it.second >= 0 }
                        .minBy { it.second }
                    val className = s.substring(classNameLocation.first - 1, classNameLocation.second)
                        .trim()
                        .replaceFirst(Regex("<.*>"), "")
                        .trim()
                    val fileName = "build/in-test-generated-ksp/sources/${testPackage.replace('.', '/')}/$className.kt"
                    Files.createDirectories(File(fileName).toPath().parent)
                    Files.deleteIfExists(Paths.get(fileName))
                    Files.writeString(Paths.get(fileName), s, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)
                    fileName
                }
                .toList()
        return this.symbolProcessFiles(sourceList)
    }

    class CompilationFailedException(message: String) : RuntimeException(message)

    data class CompileResult(val testPackage: String, val exitCode: ExitCode, val classLoader: ClassLoader, val messages: List<String>) {
        fun loadClass(className: String): Class<*> {
            return classLoader.loadClass("$testPackage.$className")!!
        }

        fun isFailed(): Boolean {
            return exitCode != ExitCode.OK
        }

        fun compilationException(): Throwable {
            val errorMessages = mutableListOf<String>()
            val indexOfFirst = messages.indexOfFirst { it.contains("error: ") || it.contains("exception: ") }
            if (indexOfFirst >= 0) {
                errorMessages.add(messages[indexOfFirst])
                for (i in indexOfFirst + 1 until messages.size) {
                    val message = messages[i]
                    if (message.contains("error: [") || message.contains("warn: [") || message.contains("warning: [") || message.contains("info: [") || message.contains("logging: [")) {
                        break
                    } else {
                        errorMessages.add(message)
                    }
                }
            }
            throw CompilationFailedException(errorMessages.joinToString("\n"))
        }

        fun assertSuccess() {
            if (isFailed()) {
                throw compilationException()
            }
        }
    }

    protected fun symbolProcessFiles(srcFiles: List<String>): CompileResult {
        return symbolProcessFiles(srcFiles, listOf())
    }

    protected fun symbolProcessFiles(srcFiles: List<String>, processorOptions: List<ProcessorOptions>): CompileResult {
        val result = KotlinTestCompiler.symbolProcess(
            srcFiles.map { Path.of(it) },
            listOf(),
            processorOptions.toKspOptions(),
            KotlinTestCompiler.koraProcessorProviders(),
            allWarningsAsErrors,
        )
        val classLoader = if (result.exitCode == ExitCode.OK) result.classLoader() else Thread.currentThread().contextClassLoader
        if (result.exitCode == ExitCode.OK) {
            println("${result.exitCode}:\n${result.messages.joinToString("\n")}")
        }
        compileResult = CompileResult(testPackage(), result.exitCode, classLoader, result.messages)
        return compileResult
    }

    protected fun new(name: String, vararg args: Any?) = compileResult.loadClass(name).declaredConstructor().newInstance(*args)!!

    private fun Class<*>.declaredConstructor() = constructors.first { !it.isSynthetic }

    interface GeneratedObject<T> : () -> T

    protected fun newGenerated(name: String, vararg args: Any?) = object : GeneratedObject<Any> {
        override fun invoke() = compileResult.loadClass(name).declaredConstructor().newInstance(*args)!!
    }

    protected fun newObject(name: String, vararg args: Any?): TestObject {
        val loadClass = compileResult.loadClass(name)
        val inst = loadClass.declaredConstructor().newInstance(*args)!!
        return TestObject(loadClass.kotlin, inst)
    }

    class TestObject(
        val objectClass: KClass<*>,
        val objectInstance: Any
    ) {

        @SuppressWarnings("unchecked")
        fun <T> invoke(method: String, vararg args: Any?): T? {
            for (repositoryClassMethod in objectClass.memberFunctions) {
                if (repositoryClassMethod.name == method && repositoryClassMethod.parameters.size == args.size + 1) {
                    try {
                        val realArgs = Array(args.size + 1) {
                            if (it == 0) {
                                objectInstance
                            } else {
                                args[it - 1]
                            }
                        }

                        val result = if (repositoryClassMethod.isSuspend) {
                            runBlocking(Context.Kotlin.asCoroutineContext(Context.current())) { repositoryClassMethod.callSuspend(*realArgs) }
                        } else {
                            repositoryClassMethod.call(*realArgs)
                        }
                        return when (result) {
                            is Mono<*> -> result.block()
                            is Future<*> -> result.get()
                            else -> result
                        } as T?
                    } catch (e: InvocationTargetException) {
                        throw e.targetException
                    }
                }
            }
            throw IllegalArgumentException()
        }
    }


    companion object {
        var classpath: List<String>

        init {

            val classGraph = ClassGraph()
                .enableSystemJarsAndModules()
                .removeTemporaryFilesAfterScan()

            val classpaths = classGraph.classpathFiles
            val modules = classGraph.modules
                .asSequence()
                .filterNotNull()
                .map { it.locationFile }

            classpath = (classpaths.asSequence() + modules)
                .filterNotNull()
                .map { it.toString() }
                .distinct()
                .toList()
        }
    }


}
