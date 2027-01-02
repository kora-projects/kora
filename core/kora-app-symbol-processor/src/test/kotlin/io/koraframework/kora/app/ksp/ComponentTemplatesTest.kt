package io.koraframework.kora.app.ksp

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test

class ComponentTemplatesTest : AbstractKoraAppProcessorTest() {
    @Test
    fun testComponent() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                fun dep() = 10
                @Root
                fun test(testClass: TestClass<Int>) = ""
            }
            """.trimIndent(),
            """
            @Component
            class TestClass<T>(dep: T)
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(3)
        draw.init()
    }

    @Test
    fun testModule() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                fun dep() = 10
                fun <T> test(dep: T) = TestClass<T>(dep)
                @Root
                fun test(testClass: TestClass<Int>) = ""
            }
            """.trimIndent(),
            """
            class TestClass<T>(dep: T)
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(3)
        draw.init()
    }

    @Test
    fun testOuterTypeParamsMatchCorrectly() {
        compile("""
                @KoraApp
                interface ExampleApplication {
                    fun <T> dependency1(): MyJsonWriterImpl<List<T>> {return MyJsonWriterImpl()}
                    interface MyJsonWriter<T>
                    class MyJsonWriterImpl<T> : MyJsonWriter<T>

                    @Root
                    fun root(o: MyJsonWriter<List<String>>): Any = o
                }
                """);
    }

    @Test
    fun testStarProjectionIsNotATemplate() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                interface Contract<T>
                class ContractImpl : Contract<String>

                fun contract(): Contract<*> = ContractImpl()

                @Root
                fun root(contract: Contract<*>): Any = contract
            }
            """
        )
        draw.init()
    }

    @Test
    fun testTemplateWithAnotherTypeArgumentIsSkipped() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                class Mapper<A, B>

                fun <T> stringMapper(): Mapper<T, String> = throw IllegalStateException()

                fun <T> objectMapper(): Mapper<T, Any> = Mapper()

                @Root
                fun root(mapper: Mapper<Int, Any>): Any = mapper
            }
            """
        )
        Assertions.assertThat(draw.nodes).hasSize(2)
        draw.init()
    }

    @Test
    fun testTemplateWithUnboundTypeParameterReportsNoComponent() {
        val message = errorMessage(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(mapper: Mapper<String>): Any = mapper
            }
            """.trimIndent(),
            """
            interface Mapper<T>

            @Component
            class MapperImpl<A, B> : Mapper<A>
            """.trimIndent()
        )
        Assertions.assertThat(message).startsWith("No component found for dependency:")
    }
}
