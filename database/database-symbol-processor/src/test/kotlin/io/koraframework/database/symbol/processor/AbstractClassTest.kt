package io.koraframework.database.symbol.processor

import io.koraframework.aop.symbol.processor.AopSymbolProcessorProvider
import io.koraframework.database.symbol.processor.jdbc.AbstractJdbcRepositoryTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.slf4j.ILoggerFactory
import org.slf4j.Logger
import kotlin.reflect.KVisibility
import kotlin.reflect.full.declaredMemberFunctions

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
            abstract class BaseRepository {
                @io.koraframework.logging.common.annotation.Log
                internal open fun ordinary() {}
            }

            @Repository
            abstract class TestRepository : BaseRepository(), JdbcRepository {
                @io.koraframework.logging.common.annotation.Log
                @Query("INSERT INTO table(value) VALUES (:value)")
                abstract fun query(value: String)

                override fun ordinary() {}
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

            abstract class BaseRepository {
                @Log
                internal open fun query(value: Int) {}
            }

            @Repository
            abstract class TestRepository : BaseRepository(), JdbcRepository {
                override fun query(value: Int) {}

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

    @Test
    fun testAspectRunsOnInternalOpenRepositoryMethod() {
        compile0(listOf(RepositorySymbolProcessorProvider(), AopSymbolProcessorProvider()), """
            import io.koraframework.logging.common.annotation.Log

            @Repository
            abstract class TestRepository : JdbcRepository {
                var calls = 0
                    private set

                @Log
                internal open fun validate() {
                    calls++
                }

                fun callValidate(): Int {
                    validate()
                    return calls
                }
            }
        """.trimIndent()).assertSuccess()

        val logger = Mockito.mock(Logger::class.java)
        val loggerFactory = Mockito.mock(ILoggerFactory::class.java)
        Mockito.`when`(loggerFactory.getLogger("${testPackage()}.\$TestRepository_Impl.validate")).thenReturn(logger)
        val implementation = loadClass("\$TestRepository_Impl")
        val proxy = loadClass("\$TestRepository_Impl__AopProxy")
        for (type in listOf(implementation, proxy)) {
            val method = type.kotlin.declaredMemberFunctions.single { it.name == "validate" }
            assertThat(method.visibility).isEqualTo(KVisibility.INTERNAL)
        }

        val repository = newObject("\$TestRepository_Impl__AopProxy", executor, loggerFactory)

        assertThat(repository.invoke<Int>("callValidate")).isEqualTo(1)
        Mockito.verify(logger).info(">")
        Mockito.verify(logger).info("<")
    }
}
