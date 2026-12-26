package io.koraframework.kora.app.ksp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PromisedProxyTest : AbstractKoraAppProcessorTest() {

    @Test
    fun proxyDelegatesMutableProperty() {
        val result = callThroughCycle(
            """
            open class Target(vararg args: String) {
                private val hidden = "hidden"
                open var value: String = "proxy"
                fun template() = "<" + value + ">"
            }
            fun createTarget() = Target().also { it.value = "component" }
            """.trimIndent(),
            "target.value.also { target.value = \"changed\" } + target.template()"
        )

        assertThat(result).isEqualTo("component<changed>")
    }

    @Test
    fun proxyDelegatesPropertiesInheritedFromGenericTypes() {
        val result = callThroughCycle(
            """
            interface Named<T> {
                val name: T
            }
            open class Base<T>(open val value: T, open var mutable: T)
            open class Target(value: String = "proxy") : Base<String>(value, value), Named<String> {
                override val name = value
            }
            fun createTarget() = Target("component")
            """.trimIndent(),
            "listOf(target.name, target.value, target.mutable).distinct().single()"
        )

        assertThat(result).isEqualTo("component")
    }

    @Test
    fun proxyImplementsPropertyInheritedFromGenericInterface() {
        val result = callThroughCycle(
            """
            interface Named<T> {
                val name: T
                var mutable: T
            }
            interface Target : Named<String>
            fun createTarget() = object : Target {
                override val name = "name"
                override var mutable = "mutable"
            }
            """.trimIndent(),
            "target.name + target.mutable"
        )

        assertThat(result).isEqualTo("namemutable")
    }

    @Test
    fun proxyDelegatesGenericAndVarargFunctions() {
        val result = callThroughCycle(
            """
            interface Target {
                fun <T : Any> pick(first: T, second: T?): T?
                fun count(vararg values: String): Int
            }
            fun createTarget() = object : Target {
                override fun <T : Any> pick(first: T, second: T?) = second
                override fun count(vararg values: String) = values.size
            }
            """.trimIndent(),
            "target.pick(\"first\", \"second\") + target.count(\"a\", \"b\")"
        )

        assertThat(result).isEqualTo("second2")
    }

    @Test
    fun proxyDelegatesMembersOfGenericInterface() {
        val result = callThroughCycle(
            """
            interface Box<T> {
                val value: T
                fun <R> map(mapper: (T) -> R): R
            }
            fun createTarget() = object : Box<String> {
                override val value = "value"
                override fun <R> map(mapper: (String) -> R) = mapper(value)
            }
            """.trimIndent(),
            "target.value + target.map { it.length }",
            "Box<String>"
        )

        assertThat(result).isEqualTo("value5")
    }

    @Test
    fun proxySkipsMembersThatCannotBeCalledOnComponent() {
        val result = callThroughCycle(
            """
            open class Target : java.io.ByteArrayOutputStream() {
                protected open val hidden = "hidden"
                protected open fun hiddenFunction() = hidden
            }
            fun createTarget() = Target().also { it.write(1) }
            """.trimIndent(),
            "target.size()"
        )

        assertThat(result).isEqualTo(1)
    }

    @Test
    fun graphCallsLifecycleAndRefreshOfComponentOnce() {
        val result = callThroughCycle(
            """
            interface Target : Lifecycle, RefreshListener {
                fun calls(): String
            }
            fun createTarget() = object : Target {
                private var calls = ""
                override fun init() { calls += "init;" }
                override fun release() {}
                override fun graphRefreshed() { calls += "refreshed;" }
                override fun calls() = calls
            }
            """.trimIndent(),
            "target.calls()"
        )

        assertThat(result).isEqualTo("init;refreshed;")
    }

    /**
     * Compiles a graph where the target and `Consumer` depend on each other, so `Consumer` gets a proxy of the target.
     *
     * @return result of the expression evaluated in `Consumer` after the graph is initialized
     */
    private fun callThroughCycle(targetSource: String, expression: String, targetType: String = "Target"): Any? {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication {
                class Consumer(private val target: $targetType) {
                    fun call(): Any? = $expression
                }

                @Root
                fun target(consumer: Consumer): $targetType = createTarget()

                fun consumer(target: $targetType) = Consumer(target)
            }

            """.trimIndent() + targetSource
        )
        val consumerClass = loadClass("ExampleApplication\$Consumer")
        val graph = draw.init()
        try {
            val consumer = draw.nodes.map { graph.get(it) as Any }.first { consumerClass.isInstance(it) }
            return consumerClass.getMethod("call").invoke(consumer)
        } finally {
            graph.release()
        }
    }
}
