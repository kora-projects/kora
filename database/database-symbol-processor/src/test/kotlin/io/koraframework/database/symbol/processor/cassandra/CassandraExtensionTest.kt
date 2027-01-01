package io.koraframework.database.symbol.processor.cassandra

import io.koraframework.database.symbol.processor.RepositorySymbolProcessorProvider
import io.koraframework.kora.app.ksp.KoraAppProcessorProvider
import org.junit.jupiter.api.Test

class CassandraExtensionTest : AbstractCassandraRepositoryTest() {
    @Test
    fun testEntityRowMapper() {
        compile0(
            listOf(KoraAppProcessorProvider(), CassandraEntitySymbolProcessorProvider()),
            """
            @KoraApp
            interface TestApp : CassandraMapperModule {
                @Root
                fun root(m: CassandraRowMapper<TestEntity>) = ""
            }
            """.trimIndent(),
            """
            @EntityCassandra
            data class TestEntity(val value: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun testEntityListResultSetMapper() {
        compile0(
            listOf(KoraAppProcessorProvider(), CassandraEntitySymbolProcessorProvider()),
            """
            @KoraApp
            interface TestApp : CassandraMapperModule {
                @Root
                fun root(m: CassandraResultSetMapper<List<TestEntity>>) = ""
            }
            """.trimIndent(),
            """
            @EntityCassandra
            data class TestEntity(val value: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun testEntitySingleResultSetMapper() {
        compile0(
            listOf(KoraAppProcessorProvider(), CassandraEntitySymbolProcessorProvider()),
            """
            @KoraApp
            interface TestApp : CassandraMapperModule {
                @Root
                fun root(m: CassandraResultSetMapper<TestEntity>) = ""
            }
            """.trimIndent(),
            """
            @EntityCassandra
            data class TestEntity(val value: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()
    }

    @Test
    fun testGenericEntityParameterMapper() {
        compile0(
            listOf(KoraAppProcessorProvider(), RepositorySymbolProcessorProvider()),
            """
            @KoraApp
            interface Application {
                @Root fun root(repo: TestRepository) = ""

                fun executor(): CassandraExecutor = org.mockito.Mockito.mock(CassandraExecutor::class.java)

                fun rangeMapper(): CassandraParameterColumnMapper<Range<Int>> = CassandraParameterColumnMapper { _, _, _ -> }
            }
            """.trimIndent(),
            """
            typealias Period = Range<Int>

            data class Range<T>(val from: T, val to: T)

            @Repository
            interface TestRepository : CassandraRepository {
                @Query("DELETE FROM test WHERE period = :period")
                fun delete(period: Period)

                @Query("UPDATE test SET period = :period")
                fun update(period: Range<Int>)
            }
            """.trimIndent()
        )
        compileResult.assertSuccess()
    }
}
