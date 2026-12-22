package ru.tinkoff.kora.kora.app.ksp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.tinkoff.kora.ksp.common.AbstractSymbolProcessorTest
import ru.tinkoff.kora.ksp.common.KotlinTestCompiler

class InvalidTypeTest : AbstractSymbolProcessorTest() {
    private fun unresolvedReference(name: String) = if (KotlinTestCompiler.kspMajorVersion >= 2) "unresolved reference '$name'." else "unresolved reference: $name"

    @Test
    fun testUnknownTypeComponent() {
        compile0(
            """
                @ru.tinkoff.kora.common.KoraApp
                interface TestApp {
                    @Root
                    fun root() = Any()
                    fun unknownTypeComponent(): some.unknown.type.Component {
                        return null!!
                    }
                }
                
                """.trimIndent()
        )

        assertThat(compileResult.isFailed()).isTrue
        assertThat(compileResult.messages).anyMatch { it.endsWith("TestApp.kt:13:33: error: ${unresolvedReference("some")}") }
        assertThat(compileResult.messages).anyMatch { it.contains("Kora app wasn't processed because some symbols are not valid") }
    }

    @Test
    fun testUnknownTypeDependency() {
        compile0(
            """
                @ru.tinkoff.kora.common.KoraApp
                interface TestApp {
                    @Root
                    fun root(dependency: some.unknown.type.Component) = Any()
                }
                
                """.trimIndent()
        )

        assertThat(compileResult.isFailed()).isTrue
        assertThat(compileResult.messages).anyMatch { it.endsWith("TestApp.kt:12:26: error: ${unresolvedReference("some")}") }
        assertThat(compileResult.messages).anyMatch { it.contains("Kora app wasn't processed because some symbols are not valid") }
    }

    @Test
    fun testUnknownTypeWithoutKoraApp() {
        compile0(
            """
                @Component
                class TestComponent(val dependency: some.unknown.type.Component)
                
                """.trimIndent()
        )

        assertThat(compileResult.isFailed()).isTrue
        assertThat(compileResult.messages).anyMatch { it.contains("TestComponent.kt:") && it.contains("error: ${unresolvedReference("some")}") }
        assertThat(compileResult.messages).noneMatch { it.contains("Kora app wasn't processed") }
    }
}
