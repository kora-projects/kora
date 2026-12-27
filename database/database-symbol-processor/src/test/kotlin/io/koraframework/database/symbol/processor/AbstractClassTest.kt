package io.koraframework.database.symbol.processor

import io.koraframework.aop.symbol.processor.AopSymbolProcessorProvider
import io.koraframework.database.symbol.processor.jdbc.AbstractJdbcRepositoryTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AbstractClassTest : AbstractJdbcRepositoryTest() {

    @Test
    fun testAbstractClassRepository() {
        compile0(
            listOf(RepositorySymbolProcessorProvider()), """
            @Repository
            abstract class AbstractClassRepository(private val field: String?) : JdbcRepository {
                @Query("INSERT INTO table(value) VALUES (:value)")
                abstract fun abstractMethod(value: String?)
                fun nonAbstractMethod() {}
            }
        """.trimIndent()
        )

        compileResult.assertSuccess()
        assertThat(loadClass("\$AbstractClassRepository_Impl")).isFinal
    }

    @Test
    fun testAbstractClassRepositoryExtension() {
        compile0(
            listOf(RepositorySymbolProcessorProvider()), """
            @Repository
            abstract class AbstractClassRepository : JdbcRepository {
                @Query("INSERT INTO table(value) VALUES (:value)")
                abstract fun abstractMethod(value: String?)
            }
        """.trimIndent(), """
                    @KoraApp
                    interface TestApp {
                        fun factory() : io.koraframework.database.jdbc.JdbcExecutor {
                          return org.mockito.Mockito.mock(io.koraframework.database.jdbc.JdbcExecutor::class.java)
                        }
                        
                        @Root
                        fun root(repository: AbstractClassRepository) : String = "test"
                    }
                """.trimIndent()
        )

        compileResult.assertSuccess()
        assertThat(loadClass("\$AbstractClassRepository_Impl")).isFinal
    }

    @Test
    fun testAbstractClassRepositoryWithAspect() {
        compile0(listOf(RepositorySymbolProcessorProvider(), AopSymbolProcessorProvider()), """
            @Repository
            abstract class TestRepository : JdbcRepository {
                @io.koraframework.logging.common.annotation.Log
                @Query("INSERT INTO table(value) VALUES (:value)")
                abstract fun query(value: String)
            }
        """.trimIndent()).assertSuccess()

        assertThat(loadClass("\$TestRepository_Impl__AopProxy")).isNotNull()
    }

    @Test
    fun testAbstractClassRepositoryWithUnpropagatedAspect() {
        val failure = compile0(listOf(RepositorySymbolProcessorProvider(), AopSymbolProcessorProvider()), """
            @Repository
            abstract class TestRepository : JdbcRepository {
                @io.koraframework.logging.common.annotation.Log
                @Query("INSERT INTO table(value) VALUES (:value)")
                abstract fun query(value: String)

                @io.koraframework.logging.common.annotation.Log
                internal open fun ordinary() {}
            }
        """.trimIndent()).assertFailure()

        assertThat(failure.messages.filter { it.contains("AOP aspect cannot be applied to abstract class") })
            .hasSize(1)
        assertThat(failure.messages.joinToString("\n"))
            .contains("Fix:")
    }

    @Test
    fun testAspectOnOneOverloadDoesNotCoverAnother() {
        val failure = compile0(listOf(RepositorySymbolProcessorProvider(), AopSymbolProcessorProvider()), """
            import io.koraframework.logging.common.annotation.Log

            @Repository
            abstract class TestRepository : JdbcRepository {
                @Log
                internal open fun query(value: Int) {}

                @Log
                @Query("INSERT INTO table(value) VALUES (:value)")
                abstract fun query(value: String)
            }
        """.trimIndent()).assertFailure()

        assertThat(failure.messages.filter { it.contains("AOP aspect cannot be applied to abstract class") })
            .hasSize(1)
    }

    @Test
    fun testAbstractRepositoryPropagatesParameterAspect() {
        compile0(listOf(RepositorySymbolProcessorProvider(), AopSymbolProcessorProvider()), """
            import io.koraframework.logging.common.annotation.Log

            @Repository
            abstract class TestRepository : JdbcRepository {
                @Log
                @Query("INSERT INTO table(value) VALUES (:value)")
                abstract fun query(@Log value: String)
            }
        """.trimIndent()).assertSuccess()

        assertThat(loadClass("\$TestRepository_Impl__AopProxy")).isNotNull()
    }
}
