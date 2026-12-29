package io.koraframework.kora.app.ksp

import io.koraframework.application.graph.GraphCondition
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
                    private val live = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                    fun resources(): Set<String> = live
                }

                interface SwitchingRoot : Lifecycle

                open class Resource(private val name: String) : Lifecycle {
                    override fun init() { check(live.add(name)) { "Resource recreated: " + name } }
                    override fun release() { check(live.remove(name)) { "Resource released twice: " + name } }
                }
                class FallbackResource : Resource("default")
                class OverrideResource : Resource("override")
                class SharedResource : Resource("shared")

                fun fallbackResource(): FallbackResource = FallbackResource()
                fun overrideResource(): OverrideResource = OverrideResource()
                fun sharedResource(): SharedResource = SharedResource()

                fun config(): Boolean = calls.getAndIncrement() % 2 == 0

                @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun enabled(config: Boolean): GraphCondition = if (config)
                    io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition()
                else
                    io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition()

                @Root
                @DefaultComponent
                fun defaultRoot(resource: FallbackResource, shared: SharedResource): SwitchingRoot {
                    check(calls.get() != 1) { "Default factory ran while the override was selected" }
                    return service("default")
                }

                @Root
                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
                fun overrideRoot(resource: OverrideResource, shared: SharedResource): SwitchingRoot = service("override")

                private fun service(name: String): SwitchingRoot = object : SwitchingRoot {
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
        val companion = loadClass("ExampleApplication").getField("Companion").get(null)
        val live = companion.javaClass.getMethod("resources").invoke(companion) as Set<*>
        val graph = draw.copy().init()
        assertThat(live).isEqualTo(setOf("override", "shared"))
        val nodes = graph.draw().nodes
        val config = nodes.single { it.type() == Boolean::class.java || it.type() == Boolean::class.javaObjectType }
        val roots = nodes.filter { it.type().typeName.endsWith("\$SwitchingRoot") }
        val override = roots.single { runCatching { graph.get(it).toString() }.getOrNull() == "override" }
        val fallback = roots.single { it != override }
        org.assertj.core.api.Assertions.assertThatThrownBy { graph.get(fallback) }.hasMessageContaining("condition failed")

        graph.refresh(config)
        assertThat(graph.get(fallback).toString()).isEqualTo("default")
        assertThat(live).isEqualTo(setOf("default", "shared"))
        org.assertj.core.api.Assertions.assertThatThrownBy { graph.get(override) }.hasMessageContaining("condition failed")
        graph.refresh(config)
        assertThat(graph.get(override).toString()).isEqualTo("override")

        org.assertj.core.api.Assertions.assertThatThrownBy { graph.refresh(config) }.hasMessageContaining("Start failed")
        assertThat(live).isEqualTo(setOf("shared"))
        org.assertj.core.api.Assertions.assertThatThrownBy { graph.get(fallback) }.hasMessageContaining("condition failed")
        org.assertj.core.api.Assertions.assertThatThrownBy { graph.get(override) }.hasMessageContaining("condition failed")
        graph.refresh(config)
        assertThat(graph.get(override).toString()).isEqualTo("override")
        graph.refresh(config)
        assertThat(graph.get(fallback).toString()).isEqualTo("default")
        assertThatThrownBy { graph.refresh(config) }.hasMessageContaining("Start failed")
        assertThat(live).isEqualTo(setOf("shared"))
        assertThatThrownBy { graph.get(fallback) }.hasMessageContaining("condition failed")
        assertThatThrownBy { graph.get(override) }.hasMessageContaining("condition failed")
        graph.refresh(config)
        assertThat(graph.get(fallback).toString()).isEqualTo("default")
        graph.release()
        assertThat(live).isEmpty()
    }

    @Test
    fun testRequiredSelectionSwitchesAmongThreeNodes() {
        for (withDefault in listOf(false, true)) {
            val fallback = if (withDefault) """@DefaultComponent fun fallback(resource: FallbackResource, shared: SharedResource): Service = service("default", false)""" else ""
            val draw = compile(
                """
                @KoraApp
                interface ExampleApplication {
                    companion object {
                        @JvmField val CONFIG = java.util.concurrent.atomic.AtomicInteger(1)
                        @JvmField val CONSUMERS = java.util.concurrent.atomic.AtomicInteger()
                        @JvmField val ACTIVE_COUNT = java.util.concurrent.atomic.AtomicInteger()
                        @JvmField val LIVE = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                        @JvmField val ACTIVE = java.util.concurrent.atomic.AtomicReference<String>()
                    }

                    class Consumer : Lifecycle {
                        override fun init() { CONSUMERS.incrementAndGet() }
                        override fun release() { CONSUMERS.decrementAndGet() }
                    }
                    interface Service : Lifecycle
                    interface A : Service
                    interface B
                    interface C
                    interface NeedsA
                    interface NeedsCResource

                    open class Resource(private val name: String) : Lifecycle {
                        override fun init() { check(LIVE.add(name)) { "Resource recreated: " + name } }
                        override fun release() { check(LIVE.remove(name)) { "Resource released twice: " + name } }
                    }
                    class AResource : Resource("A")
                    class BResource : Resource("B")
                    class CResource : Resource("C")
                    class FallbackResource : Resource("default")
                    class SharedResource : Resource("shared")

                    fun aResource(): AResource = AResource()
                    fun bResource(): BResource = BResource()
                    fun cResource(): CResource = CResource()
                    fun fallbackResource(): FallbackResource = FallbackResource()
                    fun sharedResource(): SharedResource = SharedResource()

                    fun config(): Int = CONFIG.get()
                    @Tag(A::class)
                    fun aEnabled(config: Int): GraphCondition = GraphCondition { select(config, 1) }
                    @Tag(B::class)
                    fun bEnabled(config: Int): GraphCondition = GraphCondition { select(config, 2) }
                    @Tag(C::class)
                    fun cEnabled(config: Int): GraphCondition = GraphCondition { select(config, 4) }
                    @Tag(NeedsA::class)
                    fun needsA(config: Int): GraphCondition = GraphCondition { select(config, 8) }

                    @Conditional(tag = A::class)
                    fun a(resource: AResource, shared: SharedResource): A = service("A", false)
                    @Conditional(tag = B::class)
                    fun b(config: Int, resource: BResource, shared: SharedResource): Service = service("B", (config and 16) != 0)
                    @Conditional(tag = C::class)
                    fun c(resource: CResource, shared: SharedResource): Service = service("C", false)

                    $fallback

                    @Root
                    fun selected(service: Service, all: All<Service>): String {
                        check(all.toList() == listOf(service)) { "Unexpected collection" }
                        return service.toString()
                    }

                    @Root
                    fun consumer(service: Service): Consumer = Consumer()

                    @Root
                    @Conditional(tag = NeedsA::class)
                    fun concrete(a: A): Long = 1L

                    @Tag(NeedsCResource::class)
                    fun needsCResource(config: Int): GraphCondition = GraphCondition { select(config, 32) }

                    @Root
                    @Conditional(tag = NeedsCResource::class)
                    fun independent(resource: CResource): Double = 1.0

                    private fun select(config: Int, mask: Int): GraphCondition.ConditionResult =
                        if ((config and mask) != 0) GraphCondition.ConditionResult.matched("on")
                        else GraphCondition.ConditionResult.failed("off")

                    private fun service(name: String, fail: Boolean): A = object : A {
                        override fun init() {
                            check(ACTIVE.get() != null || CONSUMERS.get() == 0) { "Previous consumer still active" }
                            check(ACTIVE.get() == null || ACTIVE.get() == name) { "Overlap" }
                            ACTIVE.set(name)
                            ACTIVE_COUNT.incrementAndGet()
                            check(!fail) { "Start failed" }
                        }
                        override fun release() {
                            check(ACTIVE.get() == name) { "Double release" }
                            if (ACTIVE_COUNT.decrementAndGet() == 0) ACTIVE.set(null)
                        }
                        override fun toString(): String = name
                    }
                }
                """.trimIndent()
            )
            val app = loadClass("ExampleApplication")
            val config = app.getField("CONFIG").get(null) as java.util.concurrent.atomic.AtomicInteger
            val active = app.getField("ACTIVE").get(null) as java.util.concurrent.atomic.AtomicReference<*>
            val live = app.getField("LIVE").get(null) as Set<*>
            val graph = draw.copy().init()
            assertThat(live).isEqualTo(setOf("A", "shared"))
            val sharedNode = graph.draw().nodes.single { it.type().typeName.endsWith("\$SharedResource") }
            val shared = graph.get(sharedNode)
            val configNode = graph.draw().nodes.single { it.type() == Int::class.java || it.type() == Int::class.javaObjectType }
            val selected = graph.draw().nodes.single { it.type() == String::class.java }

            config.set(9)
            graph.refresh(configNode)
            assertThat(graph.get(selected)).isEqualTo("A")
            val localNode = graph.draw().nodes.single { it.type().typeName.endsWith("\$A") }
            val local = graph.get(localNode)
            graph.refresh(configNode)
            assertThat(graph.get(localNode)).isSameAs(local)
            config.set(10)
            assertThatThrownBy { graph.refresh(configNode) }.hasMessageContaining("Required dependency")
            assertThat(active.get()).isEqualTo("A")
            config.set(3)
            assertThatThrownBy { graph.refresh(configNode) }.hasMessageContaining("More than one conditional")
            assertThat(active.get()).isEqualTo("A")
            config.set(2)
            graph.refresh(configNode)
            assertThat(graph.get(selected)).isEqualTo("B")
            assertThat(live).isEqualTo(setOf("B", "shared"))
            config.set(4)
            graph.refresh(configNode)
            assertThat(graph.get(selected)).isEqualTo("C")
            assertThat(live).isEqualTo(setOf("C", "shared"))
            val cResourceNode = graph.draw().nodes.single { it.type().typeName.endsWith("\$CResource") }
            val cResource = graph.get(cResourceNode)
            config.set(33)
            graph.refresh(configNode)
            assertThat(graph.get(selected)).isEqualTo("A")
            assertThat(graph.get(cResourceNode)).isSameAs(cResource)
            assertThat(live).isEqualTo(setOf("A", "C", "shared"))
            config.set(4)
            graph.refresh(configNode)
            assertThat(live).isEqualTo(setOf("C", "shared"))
            config.set(0)
            if (withDefault) {
                graph.refresh(configNode)
                assertThat(graph.get(selected)).isEqualTo("default")
                assertThat(live).isEqualTo(setOf("default", "shared"))
            } else {
                assertThatThrownBy { graph.refresh(configNode) }.hasMessageContaining("None of conditional")
                assertThat(active.get()).isEqualTo("C")
            }
            config.set(18)
            assertThatThrownBy { graph.refresh(configNode) }.hasMessageContaining("Start failed")
            assertThat(active.get()).isNull()
            assertThat(live).isEqualTo(setOf("shared"))
            config.set(1)
            graph.refresh(configNode)
            assertThat(graph.get(selected)).isEqualTo("A")
            assertThat(live).isEqualTo(setOf("A", "shared"))
            assertThat(graph.get(sharedNode)).isSameAs(shared)
            graph.release()
            assertThat(live).isEmpty()
        }
    }
}
