package io.koraframework.kora.app.annotation.processor;

import io.koraframework.annotation.processor.common.CompileResult;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;

public class ComponentTemplatesTest extends AbstractKoraAppTest {
    @Test
    public void testComponentAnnotatedClass() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                default String dependency() { return ""; }
                @Root
                default Object root(TestClass<String> object) { return java.util.Objects.requireNonNull(object); }
            }
            """, """
            @Component
            public class TestClass<T> {
                public TestClass(T object){}
            }
            """);
        assertThat(draw.getNodes()).hasSize(3);
        draw.init();
    }

    @Test
    public void testInnerTypeParamsMatchCorrectly() {
        try {
            compile("""
                import java.util.*;
                @KoraApp
                public interface ExampleApplication {
                    default <T> MyJsonWriter<List<T>> dependency1() {return new MyJsonWriter<>();}
                
                    class MyJsonWriter<T>{}
                
                    @Root
                    default Object root(MyJsonWriter<Collection<String>> object) { return java.util.Objects.requireNonNull(object); }
                }
                """);
            Assertions.fail("Should throw an exception");
        } catch (CompileResult.CompilationFailedException e) {
            Assertions.assertThat(e)
                .hasMessageContaining("No component found for dependency:");
        }
    }

    @Test
    public void testOuterTypeParamsMatchCorrectly() {
        compile("""
            import java.util.*;
            @KoraApp
            public interface ExampleApplication {
                default <T> MyJsonWriterImpl<List<T>> dependency1() {return new MyJsonWriterImpl<>();}
            
                interface MyJsonWriter<T>{}
                class MyJsonWriterImpl<T> implements MyJsonWriter<T>{}
            
                @Root
                default Object root(MyJsonWriter<List<String>> object) { return java.util.Objects.requireNonNull(object); }
            }
            """);
    }

    @Test
    public void testObjectTypeArgumentDoesNotMatchUnboundTemplate() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class Box<T> {}
                class Mapper<T> {}

                default <T> Mapper<Box<T>> boxMapper() { return new Mapper<>(); }

                default <T> Mapper<T> mapper() { return new Mapper<>(); }

                @Root
                default Object root(Mapper<Object> object) { return java.util.Objects.requireNonNull(object); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);
        draw.init();
    }

    @Test
    public void testObjectTypeArgumentWithOnlyUnboundTemplateReportsNoComponent() {
        try {
            compile("""
                @KoraApp
                public interface ExampleApplication {
                    class Box<T> {}
                    class Mapper<T> {}

                    default <T> Mapper<Box<T>> boxMapper() { return new Mapper<>(); }

                    @Root
                    default Object root(Mapper<Object> object) { return java.util.Objects.requireNonNull(object); }
                }
                """);
            Assertions.fail("Should throw an exception");
        } catch (CompileResult.CompilationFailedException e) {
            Assertions.assertThat(e)
                .hasMessageContaining("No component found for dependency:");
        }
    }

    @Test
    public void testTemplateWithAnotherTypeArgumentIsSkipped() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class Mapper<A, B> {}

                default <T> Mapper<T, String> stringMapper() { throw new IllegalStateException(); }

                default <T> Mapper<T, Object> objectMapper() { return new Mapper<>(); }

                @Root
                default Object root(Mapper<Integer, Object> mapper) { return mapper; }
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);
        draw.init();
    }

    @Test
    public void testTemplateWithUnboundTypeParameterReportsNoComponent() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Mapper<String> mapper) { return mapper; }
            }
            """, """
            public interface Mapper<T> {}
            """, """
            @Component
            public class MapperImpl<A, B> implements Mapper<A> {}
            """);
        assertThat(message).startsWith("No component found for dependency:");
    }
}
