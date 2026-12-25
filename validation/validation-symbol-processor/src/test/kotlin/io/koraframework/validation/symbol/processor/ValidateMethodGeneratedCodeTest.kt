package io.koraframework.validation.symbol.processor

import io.koraframework.aop.symbol.processor.AopSymbolProcessorProvider
import io.koraframework.json.common.JsonNullable
import io.koraframework.validation.common.ViolationException
import io.koraframework.validation.common.constraint.ValidatorModule
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ValidateMethodGeneratedCodeTest : AbstractValidationSymbolProcessorTest(), ValidatorModule {

    @Test
    fun patternWithPercentAndSpaces() {
        compile0(
            listOf(AopSymbolProcessorProvider()),
            """
                @Component
                open class TestComponent {
                    @Validate
                    @Pattern("[0-9]+ % of the total amount that has been paid by the customer before the due date")
                    open fun test(@Pattern("[0-9]+ % of the total amount that has been paid by the customer before the due date") value: String): String {
                        return value
                    }
                }
                """.trimIndent()
        ).assertSuccess()

        val component = newObject("\$TestComponent__AopProxy", patternStringValidatorFactory())
        assertThatCode { component.invoke<Any>("test", "10 % of the total amount that has been paid by the customer before the due date") }.doesNotThrowAnyException()
        assertThatThrownBy { component.invoke<Any>("test", "10") }.isInstanceOf(ViolationException::class.java)
    }

    @Test
    fun nullableNotNullJsonNullableResultWithConstraint() {
        compile0(
            listOf(AopSymbolProcessorProvider()),
            """
                @Component
                open class TestComponent {
                    @Validate
                    @NotNull
                    @NotEmpty
                    open fun test(value: JsonNullable<String>): JsonNullable<String>? {
                        return value
                    }
                }
                """.trimIndent()
        ).assertSuccess()

        val component = newObject("\$TestComponent__AopProxy", notEmptyStringValidatorFactory())
        assertThatCode { component.invoke<Any>("test", JsonNullable.of("1")) }.doesNotThrowAnyException()
        assertThatThrownBy { component.invoke<Any>("test", JsonNullable.of("")) }.isInstanceOf(ViolationException::class.java)
        assertThatThrownBy { component.invoke<Any>("test", JsonNullable.undefined<String>()) }.isInstanceOf(ViolationException::class.java)
    }

    @Test
    fun notNullJsonNullableResultWithConstraint() {
        compile0(
            listOf(AopSymbolProcessorProvider()),
            """
                @Component
                open class TestComponent {
                    @Validate
                    @NotNull
                    @NotEmpty
                    open fun test(value: JsonNullable<String>): JsonNullable<String> {
                        return value
                    }
                }
                """.trimIndent()
        ).assertSuccess()

        val component = newObject("\$TestComponent__AopProxy", notEmptyStringValidatorFactory())
        assertThatCode { component.invoke<Any>("test", JsonNullable.of("1")) }.doesNotThrowAnyException()
        assertThatThrownBy { component.invoke<Any>("test", JsonNullable.of("")) }.isInstanceOf(ViolationException::class.java)
        assertThatThrownBy { component.invoke<Any>("test", JsonNullable.undefined<String>()) }.isInstanceOf(ViolationException::class.java)
    }
}
