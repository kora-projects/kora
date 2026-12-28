package io.koraframework.json.annotation.processor;

import org.junit.jupiter.api.Test;
import io.koraframework.json.common.JsonReader;
import io.koraframework.json.common.JsonWriter;
import io.koraframework.kora.app.annotation.processor.KoraAppProcessor;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class EnumTest extends AbstractJsonAnnotationProcessorTest {
    JsonReader<String> stringReader = JsonParser::getValueAsString;
    JsonWriter<String> stringWriter = JsonGenerator::writeString;

    @Test
    public void testEnum() {
        compile("""
            @Json
            public enum TestEnum {
              VALUE1, VALUE2
            }
            """);

        compileResult.assertSuccess();

        var mapper = mapper("TestEnum", List.of(stringReader), List.of(stringWriter));
        mapper.verify(enumConstant("TestEnum", "VALUE1"), "\"VALUE1\"");
        mapper.verify(enumConstant("TestEnum", "VALUE2"), "\"VALUE2\"");
    }

    @Test
    public void testEnumWithCustomJsonValue() {
        compile("""
            @Json
            public enum TestEnum {
              VALUE1, VALUE2;
            
              @Json
              public int intValue() {
                return ordinal();
              }
            }
            """);

        compileResult.assertSuccess();
        JsonReader<Integer> intReader = JsonParser::getIntValue;
        JsonWriter<Integer> intWriter = JsonGenerator::writeNumber;

        var mapper = mapper("TestEnum", List.of(intReader), List.of(intWriter));
        mapper.verify(enumConstant("TestEnum", "VALUE1"), "0");
        mapper.verify(enumConstant("TestEnum", "VALUE2"), "1");
    }

    @Test
    public void testEnumReaderFactory() {
        compile("""
            @Json
            public enum TestEnum {
              VALUE1("value1"), UNKNOWN("unknown");

              private final String value;
              TestEnum(String value) { this.value = value; }

              @Json
              public String value() { return this.value; }

              @JsonReader
              public static TestEnum fromValue(String value) {
                return "value1".equals(value) ? VALUE1 : UNKNOWN;
              }
            }
            """);

        compileResult.assertSuccess();
        assertThat(compileResult.warnings()).isEmpty();

        var mapper = mapper("TestEnum", List.of(stringReader), List.of(stringWriter));
        mapper.verify(enumConstant("TestEnum", "VALUE1"), "\"value1\"");
        mapper.verify(enumConstant("TestEnum", "UNKNOWN"), "\"unknown\"");
        mapper.verifyRead("\"something\"", enumConstant("TestEnum", "UNKNOWN"));
        mapper.verifyRead("null", null);
    }

    @Test
    public void testEnumReaderFactoryWithIntValue() {
        compile("""
            @JsonReader
            public enum TestEnum {
              VALUE1, UNKNOWN;

              @JsonReader
              public static TestEnum fromCode(int code) {
                return code == 1 ? VALUE1 : UNKNOWN;
              }
            }
            """);

        compileResult.assertSuccess();
        JsonReader<Integer> intReader = JsonParser::getIntValue;
        var reader = reader("TestEnum", intReader);
        assertThat(reader.read("1")).isEqualTo(enumConstant("TestEnum", "VALUE1"));
        assertThat(reader.read("42")).isEqualTo(enumConstant("TestEnum", "UNKNOWN"));
    }

    @Test
    public void testEnumReaderFactoryWithNullableValue() {
        compile("""
            @Json
            public enum TestEnum {
              VALUE1, UNKNOWN;

              @JsonReader
              public static TestEnum fromValue(@Nullable String value) {
                return value == null ? UNKNOWN : VALUE1;
              }
            }
            """);

        compileResult.assertSuccess();
        var reader = reader("TestEnum", stringReader);
        assertThat(reader.read("null")).isEqualTo(enumConstant("TestEnum", "UNKNOWN"));
    }

    @Test
    public void testEnumReaderFactoryWithCheckedException() {
        compile("""
            @Json
            public enum TestEnum {
              VALUE1;

              @JsonReader
              public static TestEnum fromValue(String value) throws java.io.IOException {
                if (value.equals("VALUE1")) return VALUE1;
                throw new java.io.IOException(value);
              }
            }
            """);

        compileResult.assertSuccess();
        assertThat(compileResult.warnings()).isEmpty();
        var reader = reader("TestEnum", stringReader);
        assertThat(reader.read("\"VALUE1\"")).isEqualTo(enumConstant("TestEnum", "VALUE1"));
        assertThatThrownBy(() -> reader.read("\"something\"")).isExactlyInstanceOf(IOException.class).hasMessage("something");
    }

    @Test
    public void testEnumReaderFactoryMustBePublicStatic() {
        for (var modifiers : List.of("private static", "public")) {
            compile(List.of(new JsonAnnotationProcessor()), """
                @Json
                public enum TestEnum {
                  VALUE1, UNKNOWN;

                  @JsonReader
                  %s TestEnum fromValue(String value) { return UNKNOWN; }
                }
                """.formatted(modifiers));

            assertThat(compileResult.errors()).singleElement()
                .satisfies(d -> assertThat(d.getMessage(Locale.US)).contains("@JsonReader factory method must be public static"));
        }
    }

    @Test
    public void testEnumWriterMethodIsRejected() {
        for (var method : List.of("static String toJson(TestEnum value) { return value.name(); }", "String toJson() { return name(); }")) {
            compile(List.of(new JsonAnnotationProcessor()), """
                @Json
                public enum TestEnum {
                  VALUE1, VALUE2;

                  @JsonWriter
                  public %s
                }
                """.formatted(method));

            assertThat(compileResult.errors()).singleElement()
                .satisfies(d -> assertThat(d.getMessage(Locale.US))
                    .contains("@JsonWriter can't be used on a method of an enum", "TestEnum#toJson", "Fix:", "with @Json"));
        }
    }

    @Test
    public void testEnumWriterMethodIsRejectedWithoutWriterAnnotationOnEnum() {
        compile(List.of(new JsonAnnotationProcessor()), """
            @JsonReader
            public enum TestEnum {
              VALUE1, VALUE2;

              @JsonWriter
              public String toJson() { return name(); }
            }
            """);

        assertThat(compileResult.errors()).singleElement()
            .satisfies(d -> assertThat(d.getMessage(Locale.US)).contains("Annotate the enum itself with @Json too"));
    }

    @Test
    public void testEnumWriterAnnotationOnMethodThatDefinesValue() {
        for (var method : List.of("@JsonWriter @Override public String toString()", "@Json @JsonWriter public String value()")) {
            compile("""
                @Json
                public enum TestEnum {
                  VALUE1, VALUE2;

                  %s { return name().toLowerCase(); }
                }
                """.formatted(method));

            compileResult.assertSuccess();
            var mapper = mapper("TestEnum", List.of(stringReader), List.of(stringWriter));
            mapper.verify(enumConstant("TestEnum", "VALUE1"), "\"value1\"");
        }
    }

    @Test
    public void testAnnotationProcessedReaderFromExtension() {
        compile(List.of(new KoraAppProcessor(), new JsonAnnotationProcessor()), """
            @io.koraframework.common.annotation.KoraApp
            public interface TestApp {
              @Json
              enum TestEnum {
                VALUE1, VALUE2
              }
            
              default io.koraframework.json.common.JsonReader<String> stringReader() { return tools.jackson.core.JsonParser::getValueAsString; }
              default io.koraframework.json.common.JsonWriter<String> stringWriter() { return tools.jackson.core.JsonGenerator::writeString; }
            
              @Root
              default String root(io.koraframework.json.common.JsonReader<TestEnum> r) {return "";}
            }
            """);

        compileResult.assertSuccess();
        assertThat(reader("TestApp_TestEnum", stringReader)).isNotNull();
    }

    @Test
    public void testAnnotationProcessedWriterFromExtension() {
        compile(List.of(new KoraAppProcessor(), new JsonAnnotationProcessor()), """
            @io.koraframework.common.annotation.KoraApp
            public interface TestApp {
              @Json
              enum TestEnum {
                VALUE1, VALUE2
              }
            
              default io.koraframework.json.common.JsonReader<String> stringReader() { return tools.jackson.core.JsonParser::getValueAsString; }
              default io.koraframework.json.common.JsonWriter<String> stringWriter() { return tools.jackson.core.JsonGenerator::writeString; }
            
              @Root
              default String root(io.koraframework.json.common.JsonWriter<TestEnum> r) {return "";}
            }
            """);

        compileResult.assertSuccess();
        assertThat(writer("TestApp_TestEnum", stringWriter)).isNotNull();
    }
}
