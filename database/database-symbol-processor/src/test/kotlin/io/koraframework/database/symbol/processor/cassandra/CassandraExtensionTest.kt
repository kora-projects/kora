package io.koraframework.database.symbol.processor.cassandra

import io.koraframework.kora.app.ksp.KoraAppProcessorProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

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

    @ParameterizedTest
    @ValueSource(strings = ["out List<TestEntity>", "out MutableList<TestEntity>"])
    fun testEntityListResultSetMapperWithProjection(type: String) {
        compileResultSetMapperRoot(type)
        compileResult.assertSuccess()
    }

    @ParameterizedTest
    @ValueSource(strings = ["List<TestEntity?>", "MutableList<TestEntity?>"])
    fun testEntityListResultSetMapperWithNullableRowIsNotFound(type: String) {
        compileResultSetMapperRoot(type)
        assertThat(compileResult.assertFailure().messages.joinToString("\n"))
            .contains("No component found for dependency")
    }

    private fun compileResultSetMapperRoot(type: String) {
        compile0(
            listOf(KoraAppProcessorProvider(), CassandraEntitySymbolProcessorProvider()),
            """
            @KoraApp
            interface TestApp : CassandraMapperModule {
                @Root
                fun root(m: CassandraResultSetMapper<$type>) = ""
            }
            """.trimIndent(),
            """
            @EntityCassandra
            data class TestEntity(val value: String)
            """.trimIndent()
        )
    }
}
