package ru.tinkoff.kora.kora.app.ksp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PlatformTypeModuleTest : AbstractKoraAppProcessorTest() {

    @Test
    fun testJavaModuleKeepsGenericArgumentsOfPlatformTypes() {
        val draw = compile(
            """
            @KoraApp
            interface ExampleApplication : ru.tinkoff.kora.kora.app.ksp.fixture.PlatformTypeJavaModule {
                @Root
                fun root(joined: String): Any = joined
            }
            """.trimIndent()
        )
        assertThat(draw.nodes).hasSize(3)
        draw.init()
    }
}
