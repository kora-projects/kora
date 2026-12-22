package ru.tinkoff.kora.json.ksp

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets

class JsonFieldTest : AbstractJsonSymbolProcessorTest() {
    private fun customReader(): ru.tinkoff.kora.json.common.JsonReader<Any?> {
        Assertions.assertThat(readerClass("TestClass").constructors).singleElement().matches { it.parameterCount == 0 }
        return reader("TestClass")
    }

    @Test
    fun testReaderCompilesWithoutWarnings() {
        allWarningsAsErrors = true
        compile("""
            @Json
            data class TestClass(val stringField: String, val intField: Int, val nullableField: String?)
        """.trimIndent())

        val o = reader("TestClass").read("""{"stringField":"test","intField":1,"nullableField":null}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", "test", 1, null))
    }

    @Test
    fun testCustomNullableReaderOnNonNullField() {
        compile("""
            @Json
            data class TestClass(@JsonField(reader = TestReader::class) val testField: String)
        """.trimIndent(), """
            class TestReader : ru.tinkoff.kora.json.common.JsonReader<String> {
                override fun read(parser: com.fasterxml.jackson.core.JsonParser): String? = parser.text
            }
        """.trimIndent())

        val o = customReader().read("""{"testField":"test"}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", "test"))
    }

    @Test
    fun testCustomNullableReaderOnJsonNullableField() {
        compile("""
            @Json
            data class TestClass(@JsonField(reader = TestReader::class) val testField: JsonNullable<String>)
        """.trimIndent(), """
            class TestReader : ru.tinkoff.kora.json.common.JsonReader<ru.tinkoff.kora.json.common.JsonNullable<String>> {
                override fun read(parser: com.fasterxml.jackson.core.JsonParser): ru.tinkoff.kora.json.common.JsonNullable<String>? = ru.tinkoff.kora.json.common.JsonNullable.of(parser.text)
            }
        """.trimIndent())

        val o = customReader().read("""{"testField":"test"}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", ru.tinkoff.kora.json.common.JsonNullable.of("test")))
    }

    @Test
    fun testTypeAliasCustomReader() {
        compile("""
            @Json
            data class TestClass(@JsonField(reader = TestReaderAlias::class) val testField: String)
        """.trimIndent(), """
            class TestReader : ru.tinkoff.kora.json.common.JsonReader<String> {
                override fun read(parser: com.fasterxml.jackson.core.JsonParser): String = parser.text
            }

            typealias TestReaderAlias = TestReader
        """.trimIndent())

        val o = customReader().read("""{"testField":"test"}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", "test"))
    }

    @Test
    fun testTypeAliasCustomWriter() {
        compile("""
            @Json
            data class TestClass(@JsonField(writer = TestWriterAlias::class) val testField: String)
        """.trimIndent(), """
            class TestWriter : ru.tinkoff.kora.json.common.JsonWriter<String> {
                override fun write(gen: com.fasterxml.jackson.core.JsonGenerator, `object`: String?) {
                    gen.writeString("custom-" + `object`)
                }
            }

            typealias TestWriterAlias = TestWriter
        """.trimIndent())

        val json = writer("TestClass").toStringUnchecked(new("TestClass", "test"))
        Assertions.assertThat(json).isEqualTo("""{"testField":"custom-test"}""")
    }

    @Test
    fun testCustomNonNullReaderOnNonNullField() {
        compile("""
            @Json
            data class TestClass(@JsonField(reader = TestReader::class) val testField: String)
        """.trimIndent(), """
            class TestReader : ru.tinkoff.kora.json.common.JsonReader<String> {
                override fun read(parser: com.fasterxml.jackson.core.JsonParser): String = parser.text
            }
        """.trimIndent())

        Assertions.assertThat(compileResult.messages).noneMatch { it.contains("Elvis operator", ignoreCase = true) }
        val o = customReader().read("""{"testField":"test"}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", "test"))
    }

    @Test
    fun testReaderWithNoSpecifiedAnnotation() {
        compile("""
            @Json
            data class TestClass(@JsonField("test_field") val testField: String)
        """.trimIndent())

        val o = reader("TestClass").read("""{"test_field":"test"}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", "test"))
    }

    @Test
    fun testReaderWithFieldAnnotation() {
        compile("""
            @Json
            data class TestClass(@field:JsonField("test_field") val testField: String)
        """.trimIndent())

        val o = reader("TestClass").read("""{"test_field":"test"}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", "test"))
    }

    @Disabled("there's no way to mark java annotation as applicable to property right now")
    @Test
    fun testReaderWithPropertyAnnotation() {
        compile("""
            @Json
            data class TestClass(@property:JsonField("test_field") val testField: String)
        """.trimIndent())

        val o = reader("TestClass").read("""{"test_field":"test"}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", "test"))
    }

    @Test
    fun testReaderWithParameterAnnotation() {
        compile("""
            @Json
            data class TestClass(@param:JsonField("test_field") val testField: String)
        """.trimIndent())

        val o = reader("TestClass").read("""{"test_field":"test"}""")
        Assertions.assertThat(o).isEqualTo(new("TestClass", "test"))
    }

    @Test
    fun testWriterWithNoSpecifiedAnnotation() {
        compile("""
            @Json
            data class TestClass(@JsonField("test_field") val testField: String)
        """.trimIndent())

        val o = writer("TestClass").toByteArray(new("TestClass", "test"))
        Assertions.assertThat(o).asString(StandardCharsets.UTF_8).isEqualTo("""{"test_field":"test"}""")
    }

    @Test
    fun testWriterWithFieldAnnotation() {
        compile("""
            @Json
            data class TestClass(@field:JsonField("test_field") val testField: String)
        """.trimIndent())

        val o = writer("TestClass").toByteArray(new("TestClass", "test"))
        Assertions.assertThat(o).asString(StandardCharsets.UTF_8).isEqualTo("""{"test_field":"test"}""")
    }

    @Disabled("there's no way to mark java annotation as applicable to property right now")
    @Test
    fun testWriterWithPropertyAnnotation() {
        compile("""
            @Json
            data class TestClass(@property:JsonField("test_field") val testField: String)
        """.trimIndent())

        val o = writer("TestClass").toByteArray(new("TestClass", "test"))
        Assertions.assertThat(o).asString(StandardCharsets.UTF_8).isEqualTo("""{"test_field":"test"}""")
    }
}
