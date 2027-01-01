package io.koraframework.json.ksp.extension

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import io.koraframework.application.graph.ApplicationGraphDraw
import io.koraframework.json.ksp.JsonSymbolProcessorProvider
import io.koraframework.kora.app.ksp.KoraAppProcessorProvider
import io.koraframework.ksp.common.AbstractSymbolProcessorTest
import io.koraframework.ksp.common.GraphUtil.toGraph

class JsonKoraExtensionTest : AbstractSymbolProcessorTest() {
    @Test
    fun testReaderFromAnnotatedClass() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            @KoraApp
            interface TestApp {
                @io.koraframework.json.common.annotation.Json
                data class TestClass(val a: String)

                @Root
                fun test(r: io.koraframework.json.common.JsonReader<TestClass>): Any = r
            }
        """.trimIndent()
        )

        compileResult.assertSuccess()
        val graph = newObject("TestAppGraph").invoke<ApplicationGraphDraw>("graph")!!
        assertThat(graph.nodes).hasSize(2)
    }

    @Test
    fun testWriterFromAnnotatedClass() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            @KoraApp
            interface TestApp {
                @io.koraframework.json.common.annotation.Json
                data class TestClass(val a: String)

                @Root
                fun test(r: io.koraframework.json.common.JsonWriter<TestClass>): Any = r
            }
        """.trimIndent()
        )

        compileResult.assertSuccess()
        val graph = newObject("TestAppGraph").invoke<ApplicationGraphDraw>("graph")!!
        assertThat(graph.nodes).hasSize(2)
    }

    @Test
    fun testReaderFromAnnotatedEnum() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                @io.koraframework.json.common.annotation.Json
                enum class TestEnum { INSTANCE }

                @Root
                fun test(r: io.koraframework.json.common.JsonReader<TestEnum>): Any = r
            }
        """.trimIndent()
        )

        compileResult.assertSuccess()
        val graph = newObject("TestAppGraph").invoke<ApplicationGraphDraw>("graph")!!
        assertThat(graph.nodes).hasSize(3)
    }

    @Test
    fun testWriterFromAnnotatedEnum() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                @io.koraframework.json.common.annotation.Json
                enum class TestEnum { INSTANCE }

                @Root
                fun test(r: io.koraframework.json.common.JsonWriter<TestEnum>): Any = r
            }
        """.trimIndent()
        )

        compileResult.assertSuccess()
        val graph = newObject("TestAppGraph").invoke<ApplicationGraphDraw>("graph")!!
        assertThat(graph.nodes).hasSize(3)
    }

    @Test
    fun testReaderFromExtensionGeneratedForSealedInterface() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            @KoraApp
            interface TestApp {
            
                @io.koraframework.json.common.annotation.JsonDiscriminatorField("type")
                @io.koraframework.json.common.annotation.Json
                sealed interface TestInterface {
                    @io.koraframework.json.common.annotation.Json
                    data class Impl1(val value: String) : TestInterface
                    @io.koraframework.json.common.annotation.Json
                    data class Impl2(val value: Int) : TestInterface
                }

                @Root
                fun test(r: io.koraframework.json.common.JsonReader<TestInterface>): Any = r
            }
        """.trimIndent()
        )

        compileResult.assertSuccess()
        val graph = newObject("TestAppGraph").invoke<ApplicationGraphDraw>("graph")!!
        assertThat(graph.nodes).hasSize(4)
    }

    @Test
    fun testWriterFromExtensionGeneratedForSealedInterface() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            @KoraApp
            interface TestApp {
            
                @io.koraframework.json.common.annotation.JsonDiscriminatorField("type")
                @io.koraframework.json.common.annotation.Json
                sealed interface TestInterface {
                    @io.koraframework.json.common.annotation.Json
                    data class Impl1(val value: String) : TestInterface
                    @io.koraframework.json.common.annotation.Json
                    data class Impl2(val value: Int) : TestInterface
                }

                @Root
                fun test(r: io.koraframework.json.common.JsonWriter<TestInterface>): Any = r
            }
        """.trimIndent()
        )

        compileResult.assertSuccess()
        val graph = newObject("TestAppGraph").invoke<ApplicationGraphDraw>("graph")!!
        assertThat(graph.nodes).hasSize(4)
    }

    @Test
    fun testReaderFromAnnotatedClassWithTypealiasFields() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            typealias Names = List<String>
            typealias InnerAlias = TestApp.Inner

            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                @io.koraframework.json.common.annotation.Json
                data class Inner(val v: Int)

                @io.koraframework.json.common.annotation.Json
                data class TestClass(val names: Names, val inner: InnerAlias)

                @Root
                fun test(r: io.koraframework.json.common.JsonReader<TestClass>): Any = r
            }
        """.trimIndent()
        )

        compileResult.assertSuccess()
    }

    @Test
    fun testMutableCollectionFieldsReadAsMutableAndWrite() {
        allWarningsAsErrors = true
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            import io.koraframework.json.common.JsonReader
            import io.koraframework.json.common.JsonWriter
            import io.koraframework.json.common.annotation.Json

            @Json
            data class Item(val v: Int)

            @Json
            data class TestClass(
                val list: MutableList<Item>,
                val set: MutableSet<String>,
                val map: MutableMap<String, Int>,
                val nested: MutableList<MutableList<Int>>,
                val inMap: Map<String, MutableSet<Int>>,
                val nullableElements: MutableList<MutableList<Int>?>,
                val optional: MutableList<Int>?
            ) {
                fun addToAll() {
                    list.add(Item(9))
                    set.add("z")
                    map["z"] = 9
                    nested.forEach { it.add(9) }
                    nested.add(mutableListOf())
                    inMap.values.forEach { it.add(9) }
                    nullableElements.forEach { it?.add(9) }
                    nullableElements.add(null)
                    optional?.add(9)
                }
            }

            class Holder(private val reader: JsonReader<TestClass>, private val writer: JsonWriter<TestClass>) {
                fun readAddWrite(json: String): String {
                    val value = reader.read(json)!!
                    value.addToAll()
                    return writer.toString(value)
                }
            }

            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                @Root
                fun holder(reader: JsonReader<TestClass>, writer: JsonWriter<TestClass>) = Holder(reader, writer)
            }
        """.trimIndent()
        )
        compileResult.assertSuccess()
        val holder = holder()

        assertThat(holder.invoke<String>("readAddWrite", """{"list":[],"set":[],"map":{},"nested":[],"inMap":{"a":[]},"nullableElements":[],"optional":[]}"""))
            .isEqualTo("""{"list":[{"v":9}],"set":["z"],"map":{"z":9},"nested":[[]],"inMap":{"a":[9]},"nullableElements":[null],"optional":[9]}""")
        assertThat(holder.invoke<String>("readAddWrite", """{"list":[{"v":1}],"set":["b","a"],"map":{"b":2,"a":1},"nested":[[],[1]],"inMap":{"a":[1]},"nullableElements":[null,[1]],"optional":null}"""))
            .isEqualTo("""{"list":[{"v":1},{"v":9}],"set":["b","a","z"],"map":{"b":2,"a":1,"z":9},"nested":[[9],[1,9],[]],"inMap":{"a":[1,9]},"nullableElements":[null,[1,9],null]}""")
    }

    @Test
    fun testMutableListReaderCopiesListReaderOfUser() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            import io.koraframework.json.common.JsonReader

            class Holder(private val reader: JsonReader<MutableList<String>>) {
                fun readAndAdd(json: String): List<String>? = reader.read(json)?.also { it.add("added") }
            }

            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                fun ownListReader() = JsonReader<List<String>> { parser ->
                    parser.skipChildren()
                    java.util.List.of("own")
                }

                @Root
                fun holder(reader: JsonReader<MutableList<String>>) = Holder(reader)
            }
        """.trimIndent()
        )
        compileResult.assertSuccess()

        assertThat(holder().invoke<List<String>>("readAndAdd", "[]")).containsExactly("own", "added")
    }

    @Test
    fun testMutableListReaderAndWriterOfUserWin() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            import io.koraframework.json.common.JsonReader
            import io.koraframework.json.common.JsonWriter

            class Holder(private val reader: JsonReader<Map<String, MutableList<String>?>>, private val writer: JsonWriter<Map<String, MutableList<String>?>>) {
                fun read(json: String) = reader.read(json)
                fun write(value: Map<String, MutableList<String>?>) = writer.toString(value)
            }

            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                fun ownReader() = JsonReader<MutableList<String>> { parser ->
                    parser.skipChildren()
                    mutableListOf("own")
                }

                fun ownWriter() = JsonWriter<MutableList<String>> { gen, _ -> gen.writeString("own") }

                @Root
                fun holder(reader: JsonReader<Map<String, MutableList<String>?>>, writer: JsonWriter<Map<String, MutableList<String>?>>) = Holder(reader, writer)
            }
        """.trimIndent()
        )
        compileResult.assertSuccess()
        val holder = holder()

        assertThat(holder.invoke<Map<String, List<String>>>("read", """{"a":["b"]}""")).isEqualTo(mapOf("a" to listOf("own")))
        assertThat(holder.invoke<String>("write", mapOf("a" to mutableListOf("b")))).isEqualTo("""{"a":"own"}""")
    }

    @Test
    fun testReaderAndWriterOfNullableReadOnlyCollections() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            import io.koraframework.json.common.JsonReader
            import io.koraframework.json.common.JsonWriter

            class Holder(private val reader: JsonReader<Map<String, List<Int>?>>, private val writer: JsonWriter<Map<String, List<Int>?>>) {
                fun readWrite(json: String) = writer.toString(reader.read(json))
            }

            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                @Root
                fun holder(reader: JsonReader<Map<String, List<Int>?>>, writer: JsonWriter<Map<String, List<Int>?>>) = Holder(reader, writer)
            }
        """.trimIndent()
        )
        compileResult.assertSuccess()

        assertThat(holder().invoke<String>("readWrite", """{"a":[1],"b":null}""")).isEqualTo("""{"a":[1],"b":null}""")
    }

    @Test
    fun testJavaListIsNotAnsweredAsMutableList() {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()),
            listOf(
                """
                @io.koraframework.common.annotation.Component
                public class JavaHolder {
                    public JavaHolder(io.koraframework.json.common.JsonReader<java.util.List<Integer>> reader) {}
                }
                """.trimIndent()
            ),
            """
            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                @Root
                fun root(holder: JavaHolder): Any = holder
            }
        """.trimIndent()
        )

        assertThat(compileResult.assertFailure().messages.joinToString("\n")).contains("No component found for dependency")
    }

    @ParameterizedTest
    @ValueSource(strings = ["JsonReader<MutableList<T>>", "JsonWriter<MutableList<T>>", "JsonReader<List<T>?>", "JsonWriter<List<T>?>"])
    fun testCodecOfUnboundTypeParameterIsNotFound(type: String) {
        compile0(
            listOf(KoraAppProcessorProvider(), JsonSymbolProcessorProvider()), """
            import io.koraframework.json.common.JsonReader
            import io.koraframework.json.common.JsonWriter

            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
                @Root
                fun <T> root(codec: $type): Any = codec
            }
        """.trimIndent()
        )

        assertThat(compileResult.assertFailure().messages.joinToString("\n")).contains("No component found for dependency")
    }

    private fun holder(): TestObject {
        val holder = loadClass("TestAppGraph").toGraph().use { it.findByType(loadClass("Holder"))!! }
        return TestObject(holder::class, holder)
    }
}
