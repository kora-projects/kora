package ru.tinkoff.kora.validation.symbol.processor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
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

    @Test
    fun javaConstraintWithConstantAndOnlyMaxSpecified() {
        compile0(
            listOf(ValidSymbolProcessorProvider()),
            """
            @Valid
            data class TestRecord(@ru.tinkoff.kora.validation.symbol.processor.fixture.JavaSizeWithConstant(max = 5) val value: String)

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

    @Test
    fun javaSourceConstraintWithConstantAndOnlyMaxSpecified() {
        val packageDir = Path.of("build/in-test-generated-ksp/sources", testPackage().replace('.', '/'))
        Files.createDirectories(packageDir)
        val source = packageDir.resolve("TestRecord.kt")
        Files.writeString(
            source,
            """
            package ${testPackage()}

            import ru.tinkoff.kora.validation.common.annotation.*

            @Valid
            data class TestRecord(@ru.tinkoff.kora.validation.symbol.processor.fixture.JavaSizeWithConstant(max = 5) val value: String)
            """.trimIndent()
        )
        val classLoader = ru.tinkoff.kora.ksp.common.symbolProcessFiles(
            listOf(
                source.toString(),
                "src/test/java/ru/tinkoff/kora/validation/symbol/processor/fixture/JavaSizeWithConstant.java",
            )
        )

        @Suppress("UNCHECKED_CAST")
        val validator = classLoader.loadClass(testPackage() + ".\$TestRecord_Validator")
            .constructors[0]
            .newInstance(sizeStringConstraintFactory()) as Validator<Any>
        val record = classLoader.loadClass(testPackage() + ".TestRecord")

        assertThat(validator.validate(record.constructors[0].newInstance("abc"))).isEmpty()
        assertThat(validator.validate(record.constructors[0].newInstance("abcdef"))).hasSize(1)
    }
}
