package io.koraframework.kora.app.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.common.annotation.Module;
import io.koraframework.common.annotation.Tag;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import java.io.IOException;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

public class DependencyTest extends AbstractKoraAppTest {
    @Test
    public void testSingleDependency() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class TestClass1 {}
                class TestClass2 {}
            
                default TestClass2 testClass2() { return new TestClass2(); }
                @Root
                default TestClass1 typeReference(TypeRef<TestClass2> object) { assert object != null; return new TestClass1(); }
                @Root
                default TestClass1 simpleReference(TestClass2 object) { assert object != null; return new TestClass1(); }
                @Root
                default TestClass1 nullableReference(@Nullable TestClass2 object) { assert object != null; return new TestClass1(); }
                @Root
                default TestClass1 optionalReference(Optional<TestClass2> object) { assert object.isPresent(); return new TestClass1(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(6);
        draw.init();
    }

    @Test
    public void testValueOfSingleDependency() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class TestClass1 {}
                class TestClass2 {}
            
                default TestClass2 testClass2() { return new TestClass2(); }
                @Root
                default TestClass1 valueOfReference(ValueOf<TestClass2> object) { assert object != null; return new TestClass1(); }
                @Root
                default TestClass1 valueOfOptionalReference(ValueOf<Optional<TestClass2>> object) { assert object.get().isPresent(); return new TestClass1(); }
                @Root
                default TestClass1 optionalOfValueOfReference(Optional<ValueOf<TestClass2>> object) { assert object.get().get() != null; return new TestClass1(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(6);
        draw.init();
    }

    @Test
    public void testPromiseOfSingleDependency() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class TestClass1 {}
                class TestClass2 {}
            
                @Root
                default TestClass2 testClass2() { return new TestClass2(); }
                @Root
                default TestClass1 promiseOfReference(PromiseOf<TestClass2> object) { return new TestClass1(); }
                @Root
                default TestClass1 promiseOfOptionalReference(PromiseOf<Optional<TestClass2>> object) { return new TestClass1(); }
                @Root
                default TestClass1 optionalOfPromiseOfReference(Optional<PromiseOf<TestClass2>> object) { return new TestClass1(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(6);
        draw.init();
    }

    @Test
    public void testOptionalDependencies() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class TestClass1 {}
                class TestClass2 {}
            
                @Root
                default TestClass1 nullableReference(@Nullable TestClass2 object) { return new TestClass1(); }
                @Root
                default TestClass1 optionalReference(Optional<TestClass2> object) { return new TestClass1(); }
                @Root
                default TestClass1 valueOfOptionalReference(ValueOf<Optional<TestClass2>> object) { return new TestClass1(); }
                @Root
                default TestClass1 optionalOfValueOfReference(Optional<ValueOf<TestClass2>> object) { return new TestClass1(); }
                @Root
                default TestClass1 promiseOfOptionalReference(PromiseOf<Optional<TestClass2>> object) { return new TestClass1(); }
                @Root
                default TestClass1 optionalOfPromiseOfReference(Optional<PromiseOf<TestClass2>> object) { return new TestClass1(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(9);
        draw.init();
    }

    @Test
    public void testAllDependencies() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class TestClass1 {}
                interface TestInterface1 {}
                class TestClass2 implements TestInterface1 {}
                class TestClass3 implements TestInterface1 {}
                class TestClass4 implements TestInterface1 {}
            
                @Root
                default TestClass1 allOfInterface(All<TestInterface1> all) { return new TestClass1(); }
                @Root
                default TestClass1 allOfClass(All<TestClass2> all) { return new TestClass1(); }
            
                default TestClass2 testClass2() { return new TestClass2(); }
                default TestClass3 testClass3() { return new TestClass3(); }
                default TestClass4 testClass4() { return new TestClass4(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(5);
        draw.init();
    }

    @Test
    public void testAllWithOnlyDefault() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface {}
                class TestClass implements TestInterface {}
            
                @Root
                default Object root(All<TestInterface> all) { return ""; }
            
                @DefaultComponent
                default TestClass defaultDependency() { return new TestClass(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);
        draw.init();
    }

    @Test
    public void testAllWithDefaultAndNonDefault() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface {}
                class TestClass1 implements TestInterface {}
                class TestClass2 implements TestInterface {}
            
                @Root
                default Object root1(All<TestInterface> all) { return ""; }
            
                @DefaultComponent
                default TestClass1 defaultDependency() { return new TestClass1(); }
            
                default TestClass2 nonDefaultDependency() { return new TestClass2(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(2);
        draw.init();
    }

    @Test
    public void testAllWithDefaultRequestedAfterAll() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface {}
                class TestClass1 implements TestInterface {}
                class TestClass2 implements TestInterface {}
                class Root1 {}
                class Root2 {}
                class Root3 {}
                class Root4 {}
            
                static int count(Iterable<?> all) {
                    int count = 0;
                    for (var _ : all) {
                        count++;
                    }
                    return count;
                }
            
                @Root
                default Root1 root1(All<TestInterface> all) {
                    assert count(all) == 2;
                    return new Root1();
                }
            
                @Root
                default Root2 root2(All<ValueOf<TestInterface>> all) {
                    assert count(all) == 2;
                    return new Root2();
                }
            
                @Root
                default Root3 root3(All<PromiseOf<TestInterface>> all) {
                    assert count(all) == 2;
                    return new Root3();
                }
            
                @Root
                default Root4 root4(TestClass1 cl) { return new Root4(); }
            
                @DefaultComponent
                default TestClass1 defaultDependency() { return new TestClass1(); }
            
                default TestClass2 nonDefaultDependency() { return new TestClass2(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(6);
        draw.init();
    }

    @Test
    public void testAllWithDefaultThatHasDependenciesRequestedAfterAll() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface {}
                class TestClass1 implements TestInterface {
                    boolean intercepted = false;
                }
                class TestClass2 implements TestInterface {}
                class TestInterceptor implements GraphInterceptor<TestClass1> {
                    public TestClass1 afterInit(TestClass1 value) {
                        value.intercepted = true;
                        return value;
                    }
                    public TestClass1 beforeRelease(TestClass1 value) { return value; }
                }
                class Generic<T> implements TestInterface {}
                class Root1 {}
                class Root2 {}
            
                static int count(Iterable<?> all) {
                    int count = 0;
                    for (var _ : all) {
                        count++;
                    }
                    return count;
                }
            
                @Root
                default Root1 root1(All<TestInterface> all) {
                    assert count(all) == 3;
                    for (var item : all) {
                        assert !(item instanceof TestClass1 cl) || cl.intercepted;
                    }
                    return new Root1();
                }
            
                @Root
                default Root2 root2(TestClass1 cl) { return new Root2(); }
            
                @DefaultComponent
                default TestClass1 defaultDependency(Generic<String> generic, ValueOf<Integer> value) { return new TestClass1(); }
            
                default <T> Generic<T> template() { return new Generic<>(); }
            
                default Integer value() { return 42; }
            
                default TestInterceptor interceptor(Integer value) { return new TestInterceptor(); }
            
                default TestClass2 nonDefaultDependency() { return new TestClass2(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(7);
        draw.init();
    }

    @Test
    public void testAllWithDefaultRequestedAfterAllByConditionalComponents() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface {}
                class TestClass1 implements TestInterface {}
                class TestClass2 implements TestInterface {}
                class Matched implements GraphCondition {
                    public ConditionResult eval() { return new ConditionResult.Matched("test"); }
                }
                class MatchedWithDependency extends Matched {}
                class Failed implements GraphCondition {
                    public ConditionResult eval() { return new ConditionResult.Failed("test"); }
                }
                class Root1 {}
                class Root2 {}
                class Root3 {}
            
                @Root
                @Conditional(tag = Matched.class)
                default Root1 root1(All<TestInterface> all) {
                    var items = all.iterator();
                    items.next();
                    items.next();
                    assert !items.hasNext();
                    return new Root1();
                }
            
                @Root
                @Conditional(tag = MatchedWithDependency.class)
                default Root2 root2(TestClass1 cl) { return new Root2(); }
            
                @Root
                @Conditional(tag = Failed.class)
                default Root3 root3(TestClass1 cl) { throw new IllegalStateException(); }
            
                @DefaultComponent
                default TestClass1 defaultDependency() { return new TestClass1(); }
            
                default TestClass2 nonDefaultDependency() { return new TestClass2(); }
            
                default Integer value() { return 42; }
            
                @Tag(Matched.class)
                default GraphCondition matched() { return new Matched(); }
            
                @Tag(MatchedWithDependency.class)
                default GraphCondition matchedWithDependency(Integer value) { return new MatchedWithDependency(); }
            
                @Tag(Failed.class)
                default GraphCondition failed() { return new Failed(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(9);
        draw.init();
    }

    @Test
    public void testAllWithDefaultThatDependsOnTheComponentWithAll() {
        Assertions.assertThatThrownBy(() -> compile("""
                @KoraApp
                public interface ExampleApplication {
                    interface TestInterface {}
                    class TestClass1 implements TestInterface {}
                    class TestClass2 implements TestInterface {}
                    class Collector {}
                
                    @Root
                    default Collector collector(All<TestInterface> all) { return new Collector(); }
                
                    @Root
                    default Object root(TestClass1 cl) { return ""; }
                
                    @DefaultComponent
                    default TestClass1 defaultDependency(Collector collector) { return new TestClass1(); }
                
                    default TestClass2 nonDefaultDependency() { return new TestClass2(); }
                }
                """))
            .hasMessageContaining("Circular dependency found:")
            .hasMessageContaining("Add a @Tag to this component")
            .hasMessageNotContaining("Break the cycle with ValueOf<T>");
    }

    @Test
    public void testAllWithDefaultThatRequestsTheCollectionItBelongsTo() {
        Assertions.assertThatThrownBy(() -> compile("""
                @KoraApp
                public interface ExampleApplication {
                    interface TestInterface {}
                    class TestClass1 implements TestInterface {}
                    class TestClass2 implements TestInterface {}
                
                    @Root
                    default Object root(TestClass1 cl) { return ""; }
                
                    @DefaultComponent
                    default TestClass1 defaultDependency(@Tag(Tag.Any.class) All<ValueOf<TestInterface>> all) { return new TestClass1(); }
                
                    default TestClass2 nonDefaultDependency() { return new TestClass2(); }
                }
                """))
            .hasMessageContaining("Circular dependency found:")
            .hasMessageContaining("Request All<PromiseOf<T>> instead")
            .hasMessageNotContaining("Add a @Tag to this component");

        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface {}
                class TestClass1 implements TestInterface {}
                class TestClass2 implements TestInterface {}
            
                @Root
                default Object root(TestClass1 cl) { return ""; }
            
                @DefaultComponent
                default TestClass1 defaultDependency(All<PromiseOf<TestInterface>> all) { return new TestClass1(); }
            
                default TestClass2 nonDefaultDependency() { return new TestClass2(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(3);
        draw.init();
    }

    @Test
    public void testEmptyAllOf() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface {}
            
                @Root
                default Object allOfInterface(All<TestInterface> all) { return ""; }
            }
            """);
        assertThat(draw.getNodes()).hasSize(1);
        draw.init();
    }

    @Test
    public void testAllOfValueDependencies() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class TestClass1 {}
                interface TestInterface1 {}
                class TestClass2 implements TestInterface1 {}
                class TestClass3 implements TestInterface1 {}
                class TestClass4 implements TestInterface1 {}
            
                @Root
                default TestClass1 allOfValueOfInterface(All<ValueOf<TestInterface1>> all) { return new TestClass1(); }
                @Root
                default TestClass1 allOfValueOfClass(All<ValueOf<TestClass2>> all) { return new TestClass1(); }
            
                default TestClass2 testClass2() { return new TestClass2(); }
                default TestClass3 testClass3() { return new TestClass3(); }
                default TestClass4 testClass4() { return new TestClass4(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(5);
        draw.init();
    }

    @Test
    public void testAllOfPromiseDependencies() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                class TestClass1 {}
                interface TestInterface1 {}
                class TestClass2 implements TestInterface1 {}
                class TestClass3 implements TestInterface1 {}
                class TestClass4 implements TestInterface1 {}
            
                @Root
                default TestClass1 allOfPromiseOfInterface(All<PromiseOf<TestInterface1>> all) { return new TestClass1(); }
                @Root
                default TestClass1 allOfPromiseOfClass(All<PromiseOf<TestClass2>> all) { return new TestClass1(); }
            
            
                default TestClass2 testClass2() { return new TestClass2(); }
                default TestClass3 testClass3() { return new TestClass3(); }
                default TestClass4 testClass4() { return new TestClass4(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(5);
        draw.init();
    }

    @Test
    public void testEmptyAllDependencies() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface1 {}
                class TestClass1 {}
                class TestClass2 implements TestInterface1{}
            
                @Root
                default TestClass1 allOfNothingByClass(All<TestClass2> all) { return new TestClass1(); }
                @Root
                default TestClass1 allOfValueOfNothingByClass(All<ValueOf<TestClass2>> all) { return new TestClass1(); }
                @Root
                default TestClass1 allOfPromiseOfNothingByClass(All<PromiseOf<TestClass2>> all) { return new TestClass1(); }
            
                @Root
                default TestClass1 allOfNothingByInterface(All<TestInterface1> all) { return new TestClass1(); }
                @Root
                default TestClass1 allOfValueOfNothingByInterface(All<ValueOf<TestInterface1>> all) { return new TestClass1(); }
                @Root
                default TestClass1 allOfPromiseOfNothingByInterface(All<PromiseOf<TestInterface1>> all) { return new TestClass1(); }
            }
            """);
        assertThat(draw.getNodes()).hasSize(6);
        draw.init();
    }

    @Test
    public void testRecursiveDependency() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                interface TestInterface1 {
                    private void testPrivateFunction() {}
                }
                interface TestInterface2 {}
                class TestClass2 implements TestInterface1, TestInterface2 {}
                class TestClass1 {}
            
                default TestInterface1 testInterface1(TestInterface2 p) { return new TestClass2(); }
                default TestInterface2 testInterface2(TestInterface1 p) { return new TestClass2(); }
            
                @Root
                default TestClass1 root(TestInterface1 testInterface1, TestInterface2 testInterface2) { return new TestClass1(); }
            }
            """);
        Assertions.assertThat(draw.getNodes()).hasSize(4);
        draw.init();
    }

    @Test
    public void testGraphDependency() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root1(Graph graph) { return ""; }
            
                @Root
                default Object root2(RefreshableGraph graph) { return ""; }
            }
            """);
        Assertions.assertThat(draw.getNodes()).hasSize(2);
        draw.init();
    }

    @Test
    public void testNodeDependency() {
        var draw = compile("""
            @KoraApp
            public interface ExampleApplication {
                @Root
                default Object root1(Node<String> node) { return ""; }
            
                default String component() { return ""; }
            }
            """);
        Assertions.assertThat(draw.getNodes()).hasSize(2);
        draw.init();
    }


    public @interface TestAnnotation {}

    @Test
    public void testTagIsInvalidOnFirstRound() {
        class TestProcessor extends AbstractProcessor {
            @Override
            public Set<String> getSupportedAnnotationTypes() {
                return Set.of(TestAnnotation.class.getCanonicalName());
            }

            @Override
            public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
                for (var annotation : annotations) {
                    for (var element : roundEnv.getElementsAnnotatedWith(annotation)) {
                        var type = TypeSpec.interfaceBuilder("TestModule")
                            .addAnnotation(Module.class)
                            .addMethod(MethodSpec.methodBuilder("test")
                                .addModifiers(Modifier.DEFAULT, Modifier.PUBLIC)
                                .addAnnotation(AnnotationSpec.builder(Tag.class).addMember("value", "TestModule.class").build())
                                .returns(ClassName.get(testPackage(), "TestClass"))
                                .addCode("return new TestClass();\n")
                                .build())
                            .build();
                        try {
                            JavaFile.builder(testPackage(), type).build().writeTo(processingEnv.getFiler());
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    }
                }
                return false;
            }
        }

        var compileResult = compile(List.of(new KoraAppProcessor(), new TestProcessor()), """
            import io.koraframework.common.annotation.Tag;@KoraApp
            public interface ExampleApplication {
                @Root
                default Object root(@Tag(TestModule.class) TestClass object) { return java.util.Objects.requireNonNull(object); }
            }
            """, """
            @io.koraframework.kora.app.annotation.processor.DependencyTest.TestAnnotation
            public class TestClass {
            }
            """);
        if (compileResult.isFailed()) {
            throw compileResult.compilationException();
        }
    }


}
