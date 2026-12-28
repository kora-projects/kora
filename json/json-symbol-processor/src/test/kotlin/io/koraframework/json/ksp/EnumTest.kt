package io.koraframework.json.ksp

import io.koraframework.json.common.JsonReader
import io.koraframework.json.common.JsonWriter
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser

class EnumTest : AbstractJsonSymbolProcessorTest() {
    private var stringReader = JsonReader<String> { obj: JsonParser -> obj.valueAsString }
    private var stringWriter = JsonWriter<String> { obj: JsonGenerator, text: String? -> obj.writeString(text) }

    @Test
    fun testEnum() {
        compile("""
            @Json
            enum class TestEnum {
              VALUE1, VALUE2
            }
            
            """.trimIndent())
        compileResult.assertSuccess()
        val mapper = mapper("TestEnum", listOf(stringReader), listOf(stringWriter))
        mapper.assert(enumConstant("TestEnum", "VALUE1"), "\"VALUE1\"")
        mapper.assert(enumConstant("TestEnum", "VALUE2"), "\"VALUE2\"")
    }

    @Test
    fun testEnumWithCustomJsonValue() {
        compile("""
            @Json
            enum class TestEnum {
              VALUE1, VALUE2;
              
              @Json
              fun intValue() = ordinal
            }
            """.trimIndent())
        compileResult.assertSuccess()
        val intReader = JsonReader { obj: JsonParser -> obj.intValue }
        val intWriter = JsonWriter { obj: JsonGenerator, v: Int? -> obj.writeNumber(v!!) }
        val mapper = mapper("TestEnum", listOf(intReader), listOf(intWriter))
        mapper.assert(enumConstant("TestEnum", "VALUE1"), "0")
        mapper.assert(enumConstant("TestEnum", "VALUE2"), "1")
    }

    @Test
    fun testEnumReaderFactory() {
        allWarningsAsErrors = true
        compile("""
            @Json
            enum class TestEnum(private val value: String) {
              VALUE1("value1"), UNKNOWN("unknown");

              @Json
              fun value() = value

              companion object {
                @JsonReader
                fun fromValue(value: String): TestEnum = if (value == "value1") VALUE1 else UNKNOWN
              }
            }
            """.trimIndent())
        compileResult.assertSuccess()
        val mapper = mapper("TestEnum", listOf(stringReader), listOf(stringWriter))
        mapper.assert(enumConstant("TestEnum", "VALUE1"), "\"value1\"")
        mapper.assert(enumConstant("TestEnum", "UNKNOWN"), "\"unknown\"")
        mapper.assertRead("\"something\"", enumConstant("TestEnum", "UNKNOWN"))
        mapper.assertRead("null", null)
    }

    @Test
    fun testEnumReaderFactoryWithIntValue() {
        compile("""
            @JsonReader
            enum class TestEnum {
              VALUE1, UNKNOWN;

              companion object {
                @JsonReader
                fun fromCode(code: Int): TestEnum = if (code == 1) VALUE1 else UNKNOWN
              }
            }
            """.trimIndent())
        compileResult.assertSuccess()
        val reader = reader("TestEnum", JsonReader { obj: JsonParser -> obj.intValue })
        reader.assertRead("1", enumConstant("TestEnum", "VALUE1"))
        reader.assertRead("42", enumConstant("TestEnum", "UNKNOWN"))
    }

    @Test
    fun testEnumReaderFactoryWithNullableValue() {
        allWarningsAsErrors = true
        compile("""
            @Json
            enum class TestEnum {
              VALUE1, UNKNOWN;

              companion object {
                @JsonReader
                fun fromValue(value: String?): TestEnum = if (value == null) UNKNOWN else VALUE1
              }
            }
            """.trimIndent())
        compileResult.assertSuccess()
        reader("TestEnum", stringReader).assertRead("null", enumConstant("TestEnum", "UNKNOWN"))
    }

    @Test
    fun testEnumReaderFactoryWithTypealiasOfNullableValue() {
        allWarningsAsErrors = true
        compile("""
            typealias RawValue = String?

            @Json
            enum class TestEnum {
              VALUE1, UNKNOWN;

              companion object {
                @JsonReader
                fun fromValue(value: RawValue): TestEnum = if (value == null) UNKNOWN else VALUE1
              }
            }

            @KoraApp
            interface TestApp : io.koraframework.json.common.JsonModule {
              @Root
              fun root(r: io.koraframework.json.common.JsonReader<TestEnum>): Any = r
            }
            """.trimIndent())
        compileResult.assertSuccess()
        reader("TestEnum", stringReader).assertRead("null", enumConstant("TestEnum", "UNKNOWN"))
    }

    @Test
    fun testDeprecatedEnumReaderFactory() {
        allWarningsAsErrors = true
        compile("""
            @Json
            enum class TestEnum {
              VALUE1, UNKNOWN;

              companion object {
                @Deprecated("test")
                @JsonReader
                fun fromValue(value: String): TestEnum = if (value == "value1") VALUE1 else UNKNOWN
              }
            }
            """.trimIndent())
        compileResult.assertSuccess()
        reader("TestEnum", stringReader).assertRead("\"value1\"", enumConstant("TestEnum", "VALUE1"))
    }

    @Test
    fun testReaderFactoryOfInternalEnumReturningTypealias() {
        compile("""
            internal typealias TestAlias = TestEnum

            @Json
            internal enum class TestEnum {
              VALUE1, UNKNOWN;

              companion object {
                @JsonReader
                fun fromValue(value: String): TestAlias = if (value == "value1") VALUE1 else UNKNOWN
              }
            }
            """.trimIndent())
        compileResult.assertSuccess()
        reader("TestEnum", stringReader).assertRead("\"something\"", enumConstant("TestEnum", "UNKNOWN"))
    }

    @Test
    fun testEnumReaderFactoryMustBeAccessible() {
        val factories = mapOf(
            "companion object { @JsonReader private fun fromValue(value: String): TestEnum = UNKNOWN }" to "@JsonReader factory method must be public",
            "private companion object { @JsonReader fun fromValue(value: String): TestEnum = UNKNOWN }" to "@JsonReader factory method must be declared in a companion object that is not private",
            "@JsonReader fun fromValue(value: String): TestEnum = UNKNOWN" to "@JsonReader factory method must be static",
        )
        for ((factory, message) in factories) {
            val result = compile0(listOf(JsonSymbolProcessorProvider()), """
                @Json
                enum class TestEnum {
                  VALUE1, UNKNOWN;

                  $factory
                }
                """.trimIndent())
            Assertions.assertThat(result.assertFailure().messages).anyMatch { it.contains(message) }
        }
    }

    @Test
    fun testEnumWriterMethodIsRejected() {
        val members = mapOf(
            "companion object { @JsonWriter fun toJson(value: TestEnum) = value.name }" to "TestEnum.Companion.toJson",
            "@JsonWriter fun toJson() = name" to "TestEnum.toJson",
            "@get:JsonWriter val json: String get() = name" to "TestEnum.json",
        )
        for ((member, name) in members) {
            val result = compile0(listOf(JsonSymbolProcessorProvider()), """
                @Json
                enum class TestEnum {
                  VALUE1, VALUE2;

                  $member
                }
                """.trimIndent())
            Assertions.assertThat(result.assertFailure().messages).anySatisfy {
                Assertions.assertThat(it).contains("@JsonWriter can't be used on a function or a property of an enum", name, "Fix:", "with @Json")
            }
        }
    }

    @Test
    fun testEnumWriterMethodIsRejectedWithoutWriterAnnotationOnEnum() {
        for (enumAnnotation in listOf("", "@JsonReader")) {
            for (member in listOf("@JsonWriter fun toJson() = name", "@get:JsonWriter val json: String get() = name")) {
                val result = compile0(listOf(JsonSymbolProcessorProvider()), """
                    $enumAnnotation
                    enum class TestEnum {
                      VALUE1, VALUE2;

                      $member
                    }
                    """.trimIndent())
                Assertions.assertThat(result.assertFailure().messages).anySatisfy {
                    Assertions.assertThat(it).contains("@JsonWriter can't be used on a function or a property of an enum", "Annotate the enum itself with @Json too")
                }
            }
        }
    }

    @Test
    fun testEnumWriterAnnotationOnFunctionThatDefinesValue() {
        for (function in listOf("@JsonWriter override fun toString()", "@Json @JsonWriter fun value()")) {
            compile("""
                @Json
                enum class TestEnum {
                  VALUE1, VALUE2;

                  $function = name.lowercase()
                }
                """.trimIndent())
            compileResult.assertSuccess()
            val mapper = mapper("TestEnum", listOf(stringReader), listOf(stringWriter))
            mapper.assert(enumConstant("TestEnum", "VALUE1"), "\"value1\"")
        }
    }

    @Test
    fun testAnnotationProcessedReaderFromExtension() {
        compile("""
            @io.koraframework.common.annotation.KoraApp
            public interface TestApp {
              @Json
              enum class TestEnum {
                VALUE1, VALUE2
              }

              fun stringReader(): io.koraframework.json.common.JsonReader<String> = io.koraframework.json.common.JsonReader<String> { obj -> obj.valueAsString }
              fun stringWriter(): io.koraframework.json.common.JsonWriter<String> = io.koraframework.json.common.JsonWriter<String> { obj, text -> obj.writeString(text) }

              @Root
              fun root(r: io.koraframework.json.common.JsonReader<TestEnum>) = ""
            }
            
            """.trimIndent())
        compileResult.assertSuccess()
        Assertions.assertThat(reader("TestApp_TestEnum", stringReader)).isNotNull()
    }

    @Test
    fun testAnnotationProcessedWriterFromExtension() {
        compile("""
            @io.koraframework.common.annotation.KoraApp
            interface TestApp {
              @Json
              enum class TestEnum {
                VALUE1, VALUE2
              }

              fun stringReader(): io.koraframework.json.common.JsonReader<String> = io.koraframework.json.common.JsonReader<String> { obj -> obj.valueAsString }
              fun stringWriter(): io.koraframework.json.common.JsonWriter<String> = io.koraframework.json.common.JsonWriter<String> { obj, text -> obj.writeString(text) }

              @Root
              fun root(r: io.koraframework.json.common.JsonWriter<TestEnum>) = ""
            }
            
            """.trimIndent())
        compileResult.assertSuccess()
        Assertions.assertThat(writer("TestApp_TestEnum", stringWriter)).isNotNull()
    }

    private fun enumConstant(className: String, name: String): Any {
        val clazz = this.loadClass(className);
        require(clazz.isEnum)
        for (enumConstant in clazz.enumConstants) {
            val e = enumConstant as Enum<*>
            if (e.name == name) {
                return e;
            }
        }
        throw RuntimeException("Invalid enum constant: $name");
    }
}
