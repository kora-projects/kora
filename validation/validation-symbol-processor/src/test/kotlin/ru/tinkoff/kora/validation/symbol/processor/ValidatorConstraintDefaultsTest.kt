package ru.tinkoff.kora.validation.symbol.processor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.tinkoff.kora.ksp.common.AbstractSymbolProcessorTest
import ru.tinkoff.kora.validation.common.Validator
import ru.tinkoff.kora.validation.common.constraint.ValidatorModule

class ValidatorConstraintDefaultsTest : AbstractSymbolProcessorTest(), ValidatorModule {

    override fun commonImports(): String {
        return super.commonImports() + """
            import ru.tinkoff.kora.validation.common.annotation.*;
        """.trimIndent()
    }

    @Test
    fun sizeWithOnlyMaxSpecified() {
        compile0(
            listOf(ValidSymbolProcessorProvider()),
            """
            @Valid
            data class TestRecord(@Size(max = 5) val value: String)

            """.trimIndent()
        )
        compileResult.assertSuccess()

        @Suppress("UNCHECKED_CAST")
        val validator = loadClass("\$TestRecord_Validator")
            .constructors[0]
            .newInstance(sizeStringConstraintFactory()) as Validator<Any>
        val record = loadClass("TestRecord")

        assertThat(validator.validate(record.constructors[0].newInstance("abc"))).isEmpty()
        assertThat(validator.validate(record.constructors[0].newInstance("abcdef"))).hasSize(1)
    }
}
