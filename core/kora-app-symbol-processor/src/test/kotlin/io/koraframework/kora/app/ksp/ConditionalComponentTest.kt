package io.koraframework.kora.app.ksp

import io.koraframework.application.graph.GraphCondition
import io.koraframework.application.graph.Lifecycle
import io.koraframework.ksp.common.CompilationErrorException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ConditionalComponentTest : AbstractKoraAppProcessorTest() {
    class MatchesCondition : GraphCondition {
        override fun eval(): GraphCondition.ConditionResult {
            return GraphCondition.ConditionResult.Matched("test")
        }
    }

    class FailedCondition : GraphCondition {
        override fun eval(): GraphCondition.ConditionResult {
            return GraphCondition.ConditionResult.Failed("test")
        }
    }

    @Test
    fun testConditionalOnClass() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(o: TestInterface): Any { return o }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
                fun matches(): GraphCondition { return io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition() }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun failed(): GraphCondition { return  io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition() }
            }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
            class TestClass1 : TestInterface
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
            class TestClass2 : TestInterface
            """, """
            interface TestInterface
            """
        )
        assertThat(draw.nodes).hasSize(5)
        val graph = draw.init()
        val class1Node = draw.nodes.first { it.type().toString().contains("TestClass1") }
        val class2Node = draw.nodes.first { it.type().toString().contains("TestClass2") }
        assertThat(graph.get(class1Node)).isNotNull()
        assertThatThrownBy { graph.get(class2Node) }
            .hasMessage("Graph node value was not initialized because condition failed: test")
    }

    @Test
    fun testNullableDependencyOnConditionalComponent() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(matched: TestClass1?, failed: TestClass2?): String {
                    return (if (matched == null) "null" else "matched") + "," + (if (failed == null) "null" else "failed")
                }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
                fun matches(): GraphCondition { return io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition() }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun failed(): GraphCondition { return io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition() }
            }
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
            class TestClass1
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
            class TestClass2
            """
        )
        val graph = draw.init()
        val rootNode = draw.nodes.first { it.type() == String::class.java }
        assertThat(graph.get(rootNode)).isEqualTo("matched,null")
    }

    @Test
    fun testConditionFailedOnRoot() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun root(o: TestInterface): Any { return o }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun failed(): GraphCondition { return  io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition() }
            }
            """, """
            @Component
            class TestClass1 : TestInterface
            """, """
            interface TestInterface
            """
        )
        assertThat(draw.nodes).hasSize(3)
        val graph = draw.init()
        val conditionNode = draw.nodes.first { it.type() == GraphCondition::class.java }
        for (node in draw.nodes) {
            if (node == conditionNode) {
                assertThat(graph.get(node)).isNotNull()
            } else {
                assertThatThrownBy { graph.get(node) }
                    .hasMessage("Graph node value was not initialized because condition failed: test")
            }
        }
    }

    @Test
    fun testConditionFailedOnRootWithIntermediateNode() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun root(o: TestClass1): Any { return o }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun failed(): GraphCondition { return  io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition() }
            }
            """, """
            @Component
            class TestClass1(v : TestClass2)
            """, """
            @Component
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
            class TestClass2
            """
        )
        assertThat(draw.nodes).hasSize(4)
        val graph = draw.init()
        val conditionNode = draw.nodes.first { it.type() == GraphCondition::class.java }
        for (node in draw.nodes) {
            if (node == conditionNode) {
                assertThat(graph.get(node)).isNotNull()
            } else {
                assertThatThrownBy { graph.get(node) }
            }
        }
    }

    @Test
    fun testMultipleRootConditions() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun root1(o: TestClass1): Int { return 1 }

                @Root
                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
                fun root2(o: TestClass1): String { return "" }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
                fun matches(): GraphCondition { return io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition() }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun failed(): GraphCondition { return  io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition() }
            }
            """, """
            @Component
            class TestClass1(v: TestClass2)
            """, """
            @Component
            class TestClass2
            """
        )
        assertThat(draw.nodes).hasSize(6)
        val graph = draw.init()
        for (node in draw.nodes) {
            if (node.type().equals(Integer::class.java)) {
                assertThatThrownBy { graph.get(node) }
            } else {
                assertThat(graph.get(node)).isNotNull()
            }
        }
    }

    @Test
    fun testConditionalWithAll() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(o1: All<TestInterface>, o2: All<PromiseOf<TestInterface>>, o3: All<ValueOf<TestInterface>>): Any {
                    o1.forEach(java.util.Objects::requireNonNull)
                    o2.forEach(java.util.Objects::requireNonNull)
                    o3.forEach(java.util.Objects::requireNonNull)
                    return o2.iterator().next()
                }
            
                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
                fun matches(): GraphCondition { return io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition() }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun failed(): GraphCondition { return  io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition() }
            }
            
            """.trimIndent(), """
            @Component
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
            class TestClass1: TestInterface
            """.trimIndent(), """
            @Component
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
            class TestClass2: TestInterface
            """.trimIndent(), """
            interface TestInterface
            """.trimIndent()
        )
        assertThat(draw.nodes).hasSize(5)
        val graph = draw.init()
        val class1Node = draw.nodes.first { it.type().toString().contains("TestClass1") }
        val class2Node = draw.nodes.first { it.type().toString().contains("TestClass2") }
        assertThat(graph.get(class1Node)).isNotNull()
        assertThatThrownBy { graph.get(class2Node) }
            .hasMessage("Graph node value was not initialized because condition failed: test")
    }

    @Test
    fun testConditionsWithDependencies() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(o1: TestClass1, o2: TestClass2): Any = o1

                fun dep1(): Dep1 = Dep1()

                fun dep2(): Dep2 = Dep2()

                @Tag(Cond1::class)
                fun cond1(dep: Dep1): GraphCondition = Cond1()

                @Tag(Cond2::class)
                fun cond2(dep: Dep2): GraphCondition = Cond2()
            }
            """.trimIndent(), """
            class Dep1
            """.trimIndent(), """
            class Dep2
            """.trimIndent(), """
            class Cond1 : GraphCondition {
                override fun eval(): GraphCondition.ConditionResult = GraphCondition.ConditionResult.Matched("cond1")
            }
            """.trimIndent(), """
            class Cond2 : GraphCondition {
                override fun eval(): GraphCondition.ConditionResult = GraphCondition.ConditionResult.Matched("cond2")
            }
            """.trimIndent(), """
            @Component
            @Conditional(tag = Cond1::class)
            class TestClass1
            """.trimIndent(), """
            @Component
            @Conditional(tag = Cond2::class)
            class TestClass2
            """.trimIndent()
        )

        val graph = draw.init()
        val class1Node = draw.nodes.first { it.type().toString().contains("TestClass1") }
        val class2Node = draw.nodes.first { it.type().toString().contains("TestClass2") }
        assertThat(graph.get(class1Node)).isNotNull()
        assertThat(graph.get(class2Node)).isNotNull()
    }

    @Test
    fun testConditionWithSeveralDependencies() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Root
                fun root(o: TestClass1): Any = o

                fun dep1(): Dep1 = Dep1()

                fun dep2(dep: Dep1): Dep2 = Dep2()

                fun dep3(dep: Dep2): Dep3 = Dep3()

                @Tag(Cond1::class)
                fun cond1(first: Dep1, last: Dep3): GraphCondition = Cond1()
            }
            """.trimIndent(), """
            class Dep1
            """.trimIndent(), """
            class Dep2
            """.trimIndent(), """
            class Dep3
            """.trimIndent(), """
            class Cond1 : GraphCondition {
                override fun eval(): GraphCondition.ConditionResult = GraphCondition.ConditionResult.Matched("cond1")
            }
            """.trimIndent(), """
            @Component
            @Conditional(tag = Cond1::class)
            class TestClass1
            """.trimIndent()
        )

        val graph = draw.init()
        val class1Node = draw.nodes.first { it.type().toString().contains("TestClass1") }
        assertThat(graph.get(class1Node)).isNotNull()
    }

    @Test
    fun testCycleThroughAllIsReportedAsCircularDependency() {
        assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    @Root
                    fun root(o: TestInterface): Any = o

                    @Tag(Cond1::class)
                    fun cond1(all: All<TestInterface>): GraphCondition = Cond1()
                }
                """.trimIndent(), """
                interface TestInterface
                """.trimIndent(), """
                class Cond1 : GraphCondition {
                    override fun eval(): GraphCondition.ConditionResult = GraphCondition.ConditionResult.Matched("cond1")
                }
                """.trimIndent(), """
                @Component
                @Conditional(tag = Cond1::class)
                class TestClass1 : TestInterface
                """.trimIndent()
            )
        }.isInstanceOfSatisfying(CompilationErrorException::class.java) { e ->
            assertThat(e.messages).anyMatch { it.contains("Circular dependency found:") && it.contains("Dependency cycle:") }
        }
    }

    @Test
    fun testPromisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRoot() {
        testPromisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRoot(
            """
            @Root
            fun u(a: IA): U = U(a)
            @Root
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
            fun r(b: IB): R = R(b)
            """
        )
    }

    @Test
    fun testPromisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRootDeclaredLast() {
        testPromisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRoot(
            """
            @Root
            @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
            fun r(b: IB): R = R(b)
            @Root
            fun u(a: IA): U = U(a)
            """
        )
    }

    private fun testPromisedProxyTargetIsCreatedWhenReachedOnlyThroughProxyOfUnconditionalRoot(roots: String) {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun failed(): GraphCondition = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition()

                interface IB { fun b(): String }
                interface IA { fun ib(): IB }
                class A(val b: IB) : IA { override fun ib() = b }
                class B(a: IA) : IB { override fun b() = "b" }
                class U(val a: IA)
                class R(b: IB)

                fun a(b: IB): IA = A(b)
                fun b(a: IA): IB = B(a)
            """.trimIndent() + "\n" + roots.trimIndent().prependIndent("    ") + "\n}\n"
        )
        val graph = draw.init()
        val u = graph.get(draw.nodes.first { it.type().typeName.endsWith("\$U") })!!
        val a = u.javaClass.getMethod("getA").invoke(u)
        val ia = a.javaClass.interfaces.first { it.simpleName == "IA" }
        val b = ia.getMethod("ib").invoke(a)
        val ib = b.javaClass.interfaces.first { it.simpleName == "IB" }
        assertThat(ib.getMethod("b").invoke(b)).isEqualTo("b")
    }

    @Test
    fun testNullableAndOptionalValueOfAndPromiseOfConditionalComponentAcrossRefresh() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun failed(): GraphCondition = if (conditionCalls.getAndIncrement() % 2 == 0)
                    io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition()
                else
                    io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition()

                companion object {
                    private val conditionCalls = java.util.concurrent.atomic.AtomicInteger()
                }

                class X

                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun x(): X = X()

                @Root
                fun root(ov: Optional<ValueOf<X>>, op: Optional<PromiseOf<X>>, nv: ValueOf<X>?, np: PromiseOf<X>?): String {
                    return "" + ov.isPresent + "," + op.isPresent + "," + (nv != null) + "," + (np != null)
                }
            }
            """.trimIndent()
        )
        val graph = draw.init()
        val rootNode = draw.nodes.first { it.type() == String::class.java }
        val conditionNode = draw.nodes.first { it.type() == GraphCondition::class.java }
        assertThat(graph.get(rootNode)).isEqualTo("false,false,false,false")
        graph.refresh(conditionNode)
        assertThat(graph.get(rootNode)).isEqualTo("true,true,true,true")
        graph.refresh(conditionNode)
        assertThat(graph.get(rootNode)).isEqualTo("false,false,false,false")
    }

    @Test
    fun testRequiredAndAllDependenciesUseConditionalOverrideOrDefault() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                companion object {
                    private val calls = java.util.concurrent.atomic.AtomicInteger()
                }

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun enabled(): GraphCondition = if (calls.getAndIncrement() % 2 == 0)
                    io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition()
                else
                    io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition()

                @Root
                @DefaultComponent
                fun defaultNumber(): Int = 1

                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun overrideNumber(): Int = 2

                @Root
                fun root(number: Int, numbers: All<Int>): String = number.toString() + ":" + numbers.toList()

                @Root
                fun zAllOnly(numbers: All<Int>): Long = numbers.single().toLong()
            }
            """.trimIndent()
        )
        val graph = draw.init()
        val condition = draw.nodes.first { it.type() == GraphCondition::class.java }
        val allOnly = draw.nodes.first { it.type() == Long::class.java || it.type() == Long::class.javaObjectType }
        val root = draw.nodes.first { it.type() == String::class.java }
        assertThat(graph.get(root)).isEqualTo("1:[1]")
        assertThat(graph.get(allOnly)).isEqualTo(1L)
        graph.refresh(condition)
        assertThat(graph.get(root)).isEqualTo("2:[2]")
        assertThat(graph.get(allOnly)).isEqualTo(2L)
        graph.refresh(condition)
        assertThat(graph.get(root)).isEqualTo("1:[1]")
        assertThat(graph.get(allOnly)).isEqualTo(1L)
    }

    @Test
    fun testCycleThroughConditionIsRejectedBeforeProxyGeneration() {
        org.assertj.core.api.Assertions.assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    interface Scheduler

                    @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                    fun enabled(scheduler: Scheduler): GraphCondition =
                        io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition()

                    @Root
                    @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                    fun scheduler(): Scheduler = object : Scheduler {}
                }
                """.trimIndent()
            )
        }.hasMessageContaining("Circular dependency through @Conditional")
    }

    @Test
    fun testExclusiveConditionalRootSwitchesAndLeavesBothStoppedOnInitFailure() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                companion object {
                    private val calls = java.util.concurrent.atomic.AtomicInteger()
                    private val active = java.util.concurrent.atomic.AtomicReference<String>()
                }

                fun config(): Boolean = calls.getAndIncrement() % 2 == 0

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun enabled(config: Boolean): GraphCondition = if (config)
                    io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition()
                else
                    io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition()

                @Root
                @DefaultComponent
                fun defaultRoot(): Lifecycle {
                    check(calls.get() != 1) { "Default factory ran while the override was selected" }
                    return service("default")
                }

                @Root
                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun overrideRoot(): Lifecycle = service("override")

                private fun service(name: String): Lifecycle = object : Lifecycle {
                    override fun init() {
                        check(active.compareAndSet(null, name)) { "Overlapping roots" }
                        check(calls.get() != 4 && calls.get() != 7) { "Start failed" }
                    }

                    override fun release() {
                        check(active.compareAndSet(name, null)) { "Released root twice: " + name }
                    }

                    override fun toString(): String = name
                }
            }
            """.trimIndent()
        )
        val graph = draw.copy().init()
        val nodes = graph.draw().nodes
        val config = nodes.single { it.type() == Boolean::class.java || it.type() == Boolean::class.javaObjectType }
        val roots = nodes.filter { it.type() == Lifecycle::class.java }
        val override = roots.single { runCatching { graph.get(it).toString() }.getOrNull() == "override" }
        val fallback = roots.single { it != override }
        org.assertj.core.api.Assertions.assertThatThrownBy { graph.get(fallback) }.hasMessageContaining("condition failed")

        graph.refresh(config)
        assertThat(graph.get(fallback).toString()).isEqualTo("default")
        org.assertj.core.api.Assertions.assertThatThrownBy { graph.get(override) }.hasMessageContaining("condition failed")
        graph.refresh(config)
        assertThat(graph.get(override).toString()).isEqualTo("override")

        org.assertj.core.api.Assertions.assertThatThrownBy { graph.refresh(config) }.hasMessageContaining("Start failed")
        org.assertj.core.api.Assertions.assertThatThrownBy { graph.get(fallback) }.hasMessageContaining("condition failed")
        org.assertj.core.api.Assertions.assertThatThrownBy { graph.get(override) }.hasMessageContaining("condition failed")
        graph.refresh(config)
        assertThat(graph.get(override).toString()).isEqualTo("override")
        graph.refresh(config)
        assertThat(graph.get(fallback).toString()).isEqualTo("default")
        assertThatThrownBy { graph.refresh(config) }.hasMessageContaining("Start failed")
        assertThatThrownBy { graph.get(fallback) }.hasMessageContaining("condition failed")
        assertThatThrownBy { graph.get(override) }.hasMessageContaining("condition failed")
        graph.refresh(config)
        assertThat(graph.get(fallback).toString()).isEqualTo("default")
        graph.release()
    }
}
