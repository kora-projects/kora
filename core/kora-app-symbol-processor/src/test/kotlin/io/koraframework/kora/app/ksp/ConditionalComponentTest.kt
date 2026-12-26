package io.koraframework.kora.app.ksp

import io.koraframework.application.graph.GraphCondition
import io.koraframework.ksp.common.CompilationErrorException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.function.Supplier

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
    fun testSeveralConditionalCandidatesAsNullableDependencies() {
        val draw = compileSeveralConditionalCandidates("MatchesCondition")
        val graph = draw.init()
        val rootNode = draw.nodes.first { it.type() == String::class.java }
        assertThat(graph.get(rootNode)).isEqualTo("TestClass1,TestClass1,TestClass1,TestClass1,TestClass1")
    }

    @Test
    fun testSeveralFailedConditionalCandidatesAsNullableDependencies() {
        val draw = compileSeveralConditionalCandidates("FailedCondition")
        val graph = draw.init()
        val rootNode = draw.nodes.first { it.type() == String::class.java }
        assertThat(graph.get(rootNode)).isEqualTo("null,null,null,null,null")
    }

    @Test
    fun testSeveralConditionalCandidatesAsOptionalPromise() {
        val draw = compileSeveralConditionalCandidates("MatchesCondition")
        val graph = draw.init()
        val promiseNode = draw.nodes.first { it.type().toString().contains("Supplier") }
        assertThat((graph.get(promiseNode) as Supplier<*>).get()).isEqualTo("TestClass1")
    }

    private fun compileSeveralConditionalCandidates(firstCondition: String) = compile(
        """
        @KoraApp
        interface ExampleApplication {
            @Root
            fun root(n: TestInterface?, o: Optional<TestInterface>, nv: ValueOf<TestInterface>?, vo: ValueOf<Optional<TestInterface>>, ov: Optional<ValueOf<TestInterface>>): String {
                return listOf(n, o.orElse(null), nv?.get(), vo.get().orElse(null), ov.map { it.get() }.orElse(null))
                    .joinToString(",") { it?.javaClass?.simpleName ?: "null" }
            }

            @Root
            fun promise(promise: Optional<PromiseOf<TestInterface>>): java.util.function.Supplier<String> =
                java.util.function.Supplier { promise.get().get().get().javaClass.simpleName }

            @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
            fun matches(): GraphCondition { return io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition() }

            @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
            fun failed(): GraphCondition { return io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition() }
        }
        """.trimIndent(), """
        @Component
        @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.$firstCondition::class)
        class TestClass1 : TestInterface
        """.trimIndent(), """
        @Component
        @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.FailedCondition::class)
        class TestClass2 : TestInterface
        """.trimIndent(), """
        interface TestInterface
        """.trimIndent()
    )

    @Test
    fun testSeveralConditionalCandidatesAsNodeIsReported() {
        assertThatThrownBy {
            compile(
                """
                @KoraApp
                interface ExampleApplication {
                    @Root
                    fun root(node: Node<TestInterface>): String = node.toString()

                    @Tag(io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
                    fun matches(): GraphCondition { return io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition() }
                }
                """.trimIndent(), """
                @Component
                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
                class TestClass1 : TestInterface
                """.trimIndent(), """
                @Component
                @Conditional(tag = io.koraframework.kora.app.ksp.ConditionalComponentTest.MatchesCondition::class)
                class TestClass2 : TestInterface
                """.trimIndent(), """
                interface TestInterface
                """.trimIndent()
            )
        }.isInstanceOfSatisfying(CompilationErrorException::class.java) { e ->
            assertThat(e.messages).anyMatch { it.contains("several @Conditional components match") }
        }
    }
}
