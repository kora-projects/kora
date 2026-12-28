package io.koraframework.kora.app.ksp

import io.koraframework.ksp.common.CompilationErrorException
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

open class DependencyTest : AbstractKoraAppProcessorTest() {
    @Test
    open fun testDiscoveredFinalClassDependencyTaggedDependencyNoTagOnClass() {
        Assertions.assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    class TestClass1 
                    
                    @Root
                    fun test(@Tag(TestClass1::class) testClass: TestClass1) = ""
                }
                """.trimIndent()
            )
        }
        compileResult.assertFailure()
//        Assertions.assertThat<Diagnostic<out JavaFileObject?>>(compileResult.errors()).hasSize(1)
//        Assertions.assertThat(compileResult.errors().get(0).getMessage(Locale.ENGLISH)).startsWith(
//            "Required dependency wasn't found: " +
//                "@Tag(io.koraframework.kora.app.annotation.processor.packageForDependencyTest.testDiscoveredFinalClassDependencyTaggedDependencyNoTagOnClass.ExampleApplication.TestClass1) " +
//                "io.koraframework.kora.app.annotation.processor.packageForDependencyTest.testDiscoveredFinalClassDependencyTaggedDependencyNoTagOnClass.ExampleApplication.TestClass1"
//        )
    }

    @Test
    fun testCycleInGraphResolvedWithProxy() {
        compile(
            """
            @KoraApp
            interface ExampleApplication {
                fun class1(promise: Interface1): Class1 {
                    return Class1()
                }

                fun class2(promise: PromiseOf<Class1>): Class2 {
                    return Class2("")
                }

                @Root
                fun root(class2: Class2) = Any()

                interface Interface1 {
                    val someVal: String
                    fun method() {}
                    fun methodWithReservedNameParameter(`is`: String) {}
                    private fun privateFun() {}
                }
                class Class1
                class Class2(override val someVal: String) : Interface1
            }
        """.trimIndent()
        )
    }

    @Test
    fun cycleProxyOfOpenClassWithInheritedProtectedFunction() {
        compile(
            """
            @KoraApp
            interface ExampleApplication {
                abstract class Base {
                    protected open fun hook(): Int = 1
                    protected open val protectedVal: Int = 1
                    open fun hello() = "hello"
                }
                open class Class1 : Base()
                class Class2(val value: Class1)

                @Root
                fun class1(value: Class2) = Class1()

                fun class2(value: Class1) = Class2(value)
            }
            """.trimIndent()
        ).init()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun cycleProxyOfAbstractClassWithProtectedAbstractMember(property: Boolean) {
        val member = if (property) "val hook: Int" else "fun hook(): Int"
        val implementation = if (property) "val hook = 1" else "fun hook() = 1"
        Assertions.assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    abstract class Base {
                        protected abstract $member
                    }
                    class Class1 : Base() {
                        override $implementation
                    }
                    class Class2(val value: Base)

                    @Root
                    fun class1(value: Class2): Base = Class1()

                    fun class2(value: Base) = Class2(value)
                }
                """.trimIndent()
            )
        }.isInstanceOf(CompilationErrorException::class.java)

        val messages = compileResult.assertFailure().messages.joinToString("\n")
        Assertions.assertThat(messages)
            .contains("protected abstract member 'hook'")
            .contains("Depend on an interface")
    }

    @Test
    fun testOptionalValueOf() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                fun component1() = "test"
                
                @Root
                fun root1(t: java.util.Optional<ValueOf<String>>) = Any()
                @Root
                fun root2(t: java.util.Optional<ValueOf<Int>>) = Any()

            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(5)
    }

    @Test
    fun testOptional() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                fun component1() = "test"
                
                @Root
                fun root1(t: java.util.Optional<String>) = Any()
                @Root
                fun root2(t: java.util.Optional<Int>) = Any()

            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(5)
    }


    @Test
    fun testAllWithOnlyDefault() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                interface TestInterface
                class TestClass : TestInterface

                @Root
                fun root(all: All<TestInterface>) = Any()

                @DefaultComponent
                fun defaultDependency() = TestClass()
            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(2)
        draw.init()
    }

    @Test
    fun testAllWithDefaultAndNonDefault() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                interface TestInterface {}
                class TestClass1 : TestInterface
                class TestClass2 : TestInterface

                @Root
                fun root1(all: All<TestInterface>) = Any()

                @DefaultComponent
                fun defaultDependency() = TestClass1()

                fun nonDefaultDependency() = TestClass2()
            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(2)
        draw.init()
    }

    @Test
    fun testAllWithDefaultRequestedAfterAll() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                interface TestInterface
                class TestClass1 : TestInterface
                class TestClass2 : TestInterface

                @Root
                fun root1(all: All<TestInterface>): Any {
                    check(all.count() == 2)
                    return Any()
                }

                @Root
                fun root2(all: All<ValueOf<TestInterface>>): Any {
                    check(all.count() == 2)
                    return Any()
                }

                @Root
                fun root3(all: All<PromiseOf<TestInterface>>): Any {
                    check(all.count() == 2)
                    return Any()
                }

                @Root
                fun root4(cl: TestClass1) = Any()

                @DefaultComponent
                fun defaultDependency() = TestClass1()

                fun nonDefaultDependency() = TestClass2()
            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(6)
        draw.init()
    }

    @Test
    fun testAllWithDefaultThatHasDependenciesRequestedAfterAll() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                interface TestInterface
                class TestClass1 : TestInterface {
                    var intercepted = false
                }
                class TestClass2 : TestInterface
                class TestInterceptor : GraphInterceptor<TestClass1> {
                    override fun afterInit(value: TestClass1): TestClass1 {
                        value.intercepted = true
                        return value
                    }
                    override fun beforeRelease(value: TestClass1) = value
                }
                class Generic<T> : TestInterface

                @Root
                fun root1(all: All<TestInterface>): Any {
                    check(all.count() == 3)
                    check(all.filterIsInstance<TestClass1>().all { it.intercepted })
                    return Any()
                }

                @Root
                fun root2(cl: TestClass1) = Any()

                @DefaultComponent
                fun defaultDependency(generic: Generic<String>, value: ValueOf<Int>) = TestClass1()

                fun <T> template() = Generic<T>()

                fun value() = 42

                fun interceptor(value: Int) = TestInterceptor()

                fun nonDefaultDependency() = TestClass2()
            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(7)
        draw.init()
    }

    @Test
    fun testAllWithDefaultRequestedAfterAllByConditionalComponents() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                interface TestInterface
                class TestClass1 : TestInterface
                class TestClass2 : TestInterface
                open class Matched : GraphCondition {
                    override fun eval(): GraphCondition.ConditionResult = GraphCondition.ConditionResult.Matched("test")
                }
                class MatchedWithDependency : Matched()
                class Failed : GraphCondition {
                    override fun eval(): GraphCondition.ConditionResult = GraphCondition.ConditionResult.Failed("test")
                }

                @Root
                @Conditional(tag = Matched::class)
                fun root1(all: All<TestInterface>): Any {
                    check(all.count() == 2)
                    return Any()
                }

                @Root
                @Conditional(tag = MatchedWithDependency::class)
                fun root2(cl: TestClass1) = Any()

                @Root
                @Conditional(tag = Failed::class)
                fun root3(cl: TestClass1): Any = throw IllegalStateException()

                @DefaultComponent
                fun defaultDependency() = TestClass1()

                fun nonDefaultDependency() = TestClass2()

                fun value() = 42

                @Tag(Matched::class)
                fun matched(): GraphCondition = Matched()

                @Tag(MatchedWithDependency::class)
                fun matchedWithDependency(value: Int): GraphCondition = MatchedWithDependency()

                @Tag(Failed::class)
                fun failed(): GraphCondition = Failed()
            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(9)
        draw.init()
    }

    @Test
    fun testAllWithDefaultThatDependsOnTheComponentWithAll() {
        Assertions.assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    interface TestInterface
                    class TestClass1 : TestInterface
                    class TestClass2 : TestInterface
                    class Collector

                    @Root
                    fun collector(all: All<TestInterface>) = Collector()

                    @Root
                    fun root(cl: TestClass1) = Any()

                    @DefaultComponent
                    fun defaultDependency(collector: Collector) = TestClass1()

                    fun nonDefaultDependency() = TestClass2()
                }
                """.trimIndent()
            )
        }
            .hasMessageContaining("Circular dependency found:")
            .hasMessageContaining("Add a @Tag to this component")
            .hasMessageNotContaining("Break the cycle with ValueOf<T>")
    }

    @Test
    fun testAllWithDefaultThatRequestsTheCollectionItBelongsTo() {
        Assertions.assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    interface TestInterface
                    class TestClass1 : TestInterface
                    class TestClass2 : TestInterface

                    @Root
                    fun root(cl: TestClass1) = Any()

                    @DefaultComponent
                    fun defaultDependency(@Tag(Tag.Any::class) all: All<ValueOf<TestInterface>>) = TestClass1()

                    fun nonDefaultDependency() = TestClass2()
                }
                """.trimIndent()
            )
        }
            .hasMessageContaining("Circular dependency found:")
            .hasMessageContaining("Request All<PromiseOf<T>> instead")
            .hasMessageNotContaining("Add a @Tag to this component")

        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                interface TestInterface
                class TestClass1 : TestInterface
                class TestClass2 : TestInterface

                @Root
                fun root(cl: TestClass1) = Any()

                @DefaultComponent
                fun defaultDependency(all: All<PromiseOf<TestInterface>>) = TestClass1()

                fun nonDefaultDependency() = TestClass2()
            }
            """.trimIndent()
        )
        Assertions.assertThat(draw.nodes).hasSize(3)
        draw.init()
    }

    @Test
    fun testGraphDependency() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root1(graph: Graph): String { return ""; }
            
                @Root
                fun root2(graph: RefreshableGraph): String { return ""; }
            }
            """
        );
        Assertions.assertThat(draw.nodes).hasSize(2);
        draw.init();
    }

    @Test
    fun testNodeDependency() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root1(node: Node<String>): Any { return ""; }

                fun component(): String { return ""; }
            }
            """
        );
        Assertions.assertThat(draw.nodes).hasSize(2);
        draw.init();
    }

    @Test
    fun testUnresolvedDependencyOfTemplateFactoryIsReportedAsDiagnostic() {
        Assertions.assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    class Holder<T>(val value: T)
                    class Wrapper<T>(val value: T)

                    fun <T> wrapper(holder: Holder<T>): Wrapper<T> { return Wrapper(holder.value); }

                    @Root
                    fun root(wrapper: Wrapper<String>): Any { return ""; }
                }
                """
            )
        }
            .isInstanceOf(CompilationErrorException::class.java)
            .hasMessageContaining("No component found for dependency")
            .hasMessageContaining("parameter: ")

        val messages = compileResult.assertFailure().messages.joinToString("\n")
        Assertions.assertThat(messages).doesNotContain("NoSuchElementException")
    }

    @Test
    fun testDuplicateDependencyPrintsReadableRequiredAt() {
        Assertions.assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    class Class1
                    class Class2<T>

                    @Tag(Class1::class)
                    fun c1() = Class1()

                    @Tag(Class1::class)
                    fun c2() = Class1()

                    @Root
                    fun root(@Tag(Class1::class) class1: Class1, other: Class2<Class1>?): Any { return ""; }
                }
                """
            )
        }
            .isInstanceOf(CompilationErrorException::class.java)
            .hasMessageContaining("Multiple components match dependency")

        val messages = compileResult.assertFailure().messages.joinToString("\n")
        Assertions.assertThat(messages).containsPattern(
            """ExampleApplication#root\(\n\s+@Tag\(ExampleApplication\.Class1::class\) [\w.]+\.ExampleApplication\.Class1,\n\s+ExampleApplication\.Class2<ExampleApplication\.Class1>\?\)"""
        )
        Assertions.assertThat(messages).containsPattern(
            """parameter: @Tag\(ExampleApplication\.Class1::class\) [\w.]+\.ExampleApplication\.Class1 class1"""
        )
    }

}
