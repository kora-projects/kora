package io.koraframework.kora.app.ksp

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test

class ComponentTest : AbstractKoraAppProcessorTest() {
    @Test
    fun testComponent() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun test(testClass: TestClass) = ""
            }
            """.trimIndent(),
            """
            @Component
            open class TestClass()
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(2)
        draw.init()
    }

    @Test
    fun testAbstractComponent() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun test(testClass: TestClass, testInterface: TestInterface) = ""
            }
            """.trimIndent(),
            """
            @Component
            abstract class TestClass()
            """.trimIndent(),
            """
            @Component
            interface TestInterface {}
            """.trimIndent(),
            """
            @Component
            class TestClass1() : TestClass()
            """.trimIndent(),
            """
            @Component
            class TestClass2() : TestInterface
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(3)
        draw.init()
    }

    @Test
    fun testInternalComponents() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication
            """.trimIndent(),
            """
            @Module
            internal interface InternalModule {
                fun box(): Box<Secret> = Box(Secret())
            }
            """.trimIndent(),
            """
            @Module
            interface PublicModule {
                fun label(): String = "test"
            }
            """.trimIndent(),
            """
            internal class Secret
            """.trimIndent(),
            """
            class Box<T>(val value: T)
            """.trimIndent(),
            """
            @Component
            @Root
            internal class TestClass(val box: Box<Secret>, val label: String)
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(3)
        draw.init()
        val moduleGetters = loadClass("\$ExampleApplicationImpl").declaredMethods
        Assertions.assertThat(moduleGetters.filter { it.returnType.simpleName == "PublicModule" }.map { it.name })
            .anyMatch { it.matches(Regex("getModule[0-9]+")) }
        val componentGetters = loadClass("ExampleApplicationGraph").declaredClasses
            .flatMap { it.declaredMethods.asList() }
        Assertions.assertThat(componentGetters.map { it.name })
            .anyMatch { it.matches(Regex("getComponent[0-9]+")) }
    }

    @Test
    fun testComponentWithNonPublicPrimaryConstructorUsesPublicConstructor() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                fun value(): Int = 1
                @Root
                fun test(testClass: TestClass): Any = testClass
            }
            """.trimIndent(),
            """
            @Component
            class TestClass private constructor(val value: String) {
                constructor(value: Int) : this(value.toString())
            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(3)
        draw.init()
    }

    @Test
    fun testJavaComponent() {
        compile0(
            listOf(KoraAppProcessorProvider()),
            listOf(
                """
                @io.koraframework.common.annotation.Component
                public final class TestClass {
                    public TestClass(String value) {}
                }
                """.trimIndent()
            ),
            """
            @KoraApp
            interface ExampleApplication {
                fun value(): String = "value"
                @Root
                fun test(testClass: TestClass): Any = testClass
            }
            """.trimIndent()
        ).assertSuccess()
    }
}
