package io.koraframework.kora.app.annotation.processor;

import io.koraframework.kora.app.annotation.processor.extension.ExtensionFactory;
import io.koraframework.kora.app.annotation.processor.extension.ExtensionResult;
import io.koraframework.kora.app.annotation.processor.extension.KoraExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
public class ExtensionTest extends AbstractKoraAppTest {

    /**
     * Answers a dependency on type {@code X} with the type {@code XFactory} that lies next to it:
     * with its only method, with its constructor if there are no methods, or with the type itself if there is neither
     */
    public static class FactoryMethodExtensionFactory implements ExtensionFactory {
        @Override
        public Optional<KoraExtension> create(ProcessingEnvironment processingEnvironment) {
            return Optional.of(new FactoryMethodExtension(processingEnvironment.getElementUtils()));
        }
    }

    record FactoryMethodExtension(Elements elements) implements KoraExtension {
        @Override
        public KoraExtensionDependencyGenerator getDependencyGenerator(RoundEnvironment roundEnvironment, TypeMirror typeMirror, String tag) {
            if (!(typeMirror instanceof DeclaredType declaredType)) {
                return null;
            }
            var factory = this.elements.getTypeElement(declaredType.asElement() + "Factory");
            if (factory == null) {
                return null;
            }
            var executables = new ArrayList<>(ElementFilter.methodsIn(factory.getEnclosedElements()));
            executables.addAll(ElementFilter.constructorsIn(factory.getEnclosedElements()));
            if (executables.isEmpty()) {
                return () -> new ExtensionResult.CodeBlockResult(factory, Function.identity(), factory.asType(), null, List.of(), List.of());
            }
            return () -> ExtensionResult.fromExecutable(executables.getFirst());
        }
    }

    @Test
    public void componentOfAnotherType() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Requested requested) { return requested; }
            }
            """, """
            public interface Requested {}
            """, """
            public interface RequestedFactory {
                static String create() { return ""; }
            }
            """);

        assertExtensionComponentDoesNotMatch(message, "Requested", "java.lang.String (no tags) from extension  %1$s.RequestedFactory.create".formatted(testPackage()));
    }

    @Test
    public void codeBlockOfAnotherType() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Requested requested) { return requested; }
            }
            """, """
            public interface Requested {}
            """, """
            public interface RequestedFactory {}
            """);

        assertExtensionComponentDoesNotMatch(message, "Requested", "%1$s.RequestedFactory (no tags) from extension  %1$s.RequestedFactory".formatted(testPackage()));
    }

    @Test
    public void componentWithAnotherTag() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Requested requested) { return requested; }
            }
            """, """
            public interface Requested {}
            """, """
            public interface RequestedFactory {
                @Tag(RequestedFactory.class)
                static Requested create() { return new Requested() {}; }
            }
            """);

        assertThat(message)
            .startsWith("""
                No component found for dependency:
                  %s.Requested (no tags)""".formatted(testPackage()))
            .contains("""
                Found component(s) of the same type with other tags. Maybe the tag was forgotten or mixed up:
                  - %1$s.Requested with @Tag(%1$s.RequestedFactory.class) from extension  %1$s.RequestedFactory.create
                """.formatted(testPackage()))
            .doesNotContain("Extension generated a component that does not match this dependency");
    }

    @Test
    public void templateOfAnotherType() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Requested<String> requested) { return requested; }
            }
            """, """
            public interface Requested<T> {}
            """, """
            public interface RequestedFactory {
                static <T> Optional<T> create() { return Optional.empty(); }
            }
            """);

        assertExtensionComponentDoesNotMatch(message, "Requested<java.lang.String>", "java.util.Optional<T> (no tags) from extension  %1$s.RequestedFactory.create".formatted(testPackage()));
    }

    @Test
    public void templateWithAnotherTypeArgument() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Requested<Integer, Object> requested) { return requested; }
            }
            """, """
            public interface Requested<A, B> {}
            """, """
            public interface RequestedFactory {
                static <T> Requested<T, String> create() { return new Requested<>() {}; }
            }
            """);

        assertExtensionComponentDoesNotMatch(message, "Requested<java.lang.Integer, java.lang.Object>", "%1$s.Requested<T, java.lang.String> (no tags) from extension  %1$s.RequestedFactory.create".formatted(testPackage()));
    }

    @Test
    public void templateWithUnboundTypeParameter() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Requested<String> requested) { return requested; }
            }
            """, """
            public interface Requested<T> {
                class Impl<A, B> implements Requested<A> {}
            }
            """, """
            public interface RequestedFactory {
                static <A, B> Requested.Impl<A, B> create() { return new Requested.Impl<>(); }
            }
            """);

        assertExtensionComponentDoesNotMatch(message, "Requested<java.lang.String>", "%1$s.Requested.Impl<A, B> (no tags) from extension  %1$s.RequestedFactory.create".formatted(testPackage()));
    }

    @Test
    public void templateOfClassWithUnboundTypeParameter() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Requested<String> requested) { return requested; }
            }
            """, """
            public interface Requested<T> {}
            """, """
            public class RequestedFactory<A, B> implements Requested<A> {}
            """);

        assertThat(message).startsWith("""
            No component found for dependency:
              %s.Requested<java.lang.String> (no tags)""".formatted(testPackage()));
    }

    @Test
    public void templateWithAnotherTag() {
        var message = errorMessage("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(Requested<String> requested) { return requested; }
            }
            """, """
            public interface Requested<T> {}
            """, """
            public interface RequestedFactory {
                @Tag(RequestedFactory.class)
                static <T> Requested<T> create() { return new Requested<>() {}; }
            }
            """);

        assertExtensionComponentDoesNotMatch(message, "Requested<java.lang.String>", "%1$s.Requested<T> with @Tag(%1$s.RequestedFactory.class) from extension  %1$s.RequestedFactory.create".formatted(testPackage()));
    }

    @Test
    public void templateCandidateWithUnsuitableExtensionComponentIsSkipped() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class Holder<T> {}

                default <T> Holder<T> holder1(Requested requested) { throw new IllegalStateException(); }

                default <T> Holder<T> holder2() { return new Holder<>(); }

                @Root
                default Object root(Holder<String> holder) { return holder; }
            }
            """, """
            public interface Requested {}
            """, """
            public interface RequestedFactory {
                static String create() { return ""; }
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);
        draw.init();
    }

    private void assertExtensionComponentDoesNotMatch(String message, String requestedType, String component) {
        assertThat(message)
            .startsWith("""
                No component found for dependency:
                  %s.%s (no tags)""".formatted(testPackage(), requestedType))
            .contains("""
                Note:
                  Extension generated a component that does not match this dependency:
                  - %s
                """.formatted(component));
    }
}
