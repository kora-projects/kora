package ru.tinkoff.kora.kora.app.ksp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.tinkoff.kora.ksp.common.AbstractSymbolProcessorTest

class KoraSubmoduleTest : AbstractSymbolProcessorTest() {

    @Test
    fun testSubmoduleSurvivesGeneratedRounds() {
        compile0(
            """
            @KoraSubmodule
            interface TestSubmodule {}
            """.trimIndent(),
            """
            @Module
            interface TestModule {
                fun stringComponent(): String = ""
            }
            """.trimIndent(),
            """
            @Component
            class PlainComponent(val value: String)
            """.trimIndent(),
            """
            @Component
            open class AspectComponent {
                @ru.tinkoff.kora.ksp.common.TestAspect
                open fun test() = "1"
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val submodule = loadClass("TestSubmoduleSubmoduleImpl")
        assertThat(submodule.methods.map { it.name }.filter { it.startsWith("_component") }).hasSize(3)
        val companion = loadClass("TestSubmoduleSubmoduleImpl\$Companion")
        assertThat(companion.declaredMethods.map { it.name }.filter { it.startsWith("get_module") }).hasSize(1)
    }
}
