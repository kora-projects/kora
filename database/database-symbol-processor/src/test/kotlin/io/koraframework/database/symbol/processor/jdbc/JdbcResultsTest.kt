package io.koraframework.database.symbol.processor.jdbc

import io.koraframework.common.annotation.Tag
import io.koraframework.database.common.UpdateCount
import io.koraframework.database.jdbc.mapper.result.JdbcResultSetMapper
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.sql.Statement
import kotlin.reflect.full.findAnnotations
import kotlin.reflect.jvm.jvmErasure

class JdbcResultsTest : AbstractJdbcRepositoryTest() {
    @Test
    fun testReturnVoid() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(value) VALUES ('value')")
                fun test()
            }
            
            """.trimIndent()
        )
        repository.invoke<Any>("test")
        verify(executor.mockConnection).prepareStatement("INSERT INTO test(value) VALUES ('value')")
        verify(executor.preparedStatement).execute()
    }

    @Test
    fun testReturnObject() {
        val mapper = Mockito.mock(JdbcResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                fun test(): Int
            }
            
            """.trimIndent()
        )
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(42)
        val result = repository.invoke<Any>("test")
        Assertions.assertThat(result).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
        verify(mapper).apply(executor.resultSet)
        executor.reset()
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(null)
        Assertions.assertThatThrownBy { repository.invoke<Any>("test") }.isInstanceOf(NullPointerException::class.java)
    }

    @Test
    fun testReturnNullableObject() {
        val mapper = Mockito.mock(JdbcResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                fun test(): Int?
            }
            
            """.trimIndent()
        )
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(42)
        var result = repository.invoke<Any>("test")
        Assertions.assertThat(result).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
        verify(mapper).apply(executor.resultSet)
        executor.reset()

        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(null)
        result = repository.invoke<Any>("test")
        Assertions.assertThat(result).isNull()
    }

    @Test
    fun testReturnSuspendObject() {
        val mapper = Mockito.mock(JdbcResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                fun test(): Int
            }
            
            """.trimIndent()
        )
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(42)
        whenever(executor.mockConnection.prepareStatement(any())).then {
            executor.preparedStatement
        }
        val result = repository.invoke<Any>("test")
        Assertions.assertThat(result).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
        verify(mapper).apply(executor.resultSet)
    }

    @Test
    fun testReturnSuspendVoid() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                fun test()
            }
            
            """.trimIndent()
        )
        repository.invoke<Any>("test")
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).execute()
    }

    @Test
    fun testReturnUpdateCount() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(value) VALUES ('test')")
                fun test(): UpdateCount
            }
            
            """.trimIndent()
        )
        whenever(executor.preparedStatement.executeLargeUpdate()).thenReturn(42L)
        val result = repository.invoke<UpdateCount>("test")
        Assertions.assertThat(result?.value).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("INSERT INTO test(value) VALUES ('test')")
        verify(executor.preparedStatement).executeLargeUpdate()
    }

    @Test
    fun testReturnBatchUpdateCount() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(value) VALUES (:value)")
                fun test(@Batch value: List<String>): UpdateCount
            }
            
            """.trimIndent()
        )
        whenever(executor.preparedStatement.executeLargeBatch()).thenReturn(longArrayOf(42, 43))
        val result = repository.invoke<UpdateCount>("test", listOf("test1", "test2"))
        Assertions.assertThat(result?.value).isEqualTo(85)
        verify(executor.mockConnection).prepareStatement("INSERT INTO test(value) VALUES (?)")
        verify(executor.preparedStatement).executeLargeBatch()
    }

    @Test
    fun testReturnBatchGeneratedIds() {
        val repository = compile(
            listOf<Any>(JdbcResultSetMapper.listResultSetMapper { r -> r.getLong(1) }), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("INSERT INTO test(value) VALUES (:value)")
                @Id
                fun test(@Batch value: List<String>): List<Long>
            }
            """.trimIndent()
        )
        whenever(executor.preparedStatement.executeLargeBatch()).thenReturn(longArrayOf(1L, 1L))
        whenever(executor.preparedStatement.generatedKeys).thenReturn(executor.resultSet)
        whenever(executor.resultSet.next()).thenReturn(true, true, false)
        whenever(executor.resultSet.getLong(1)).thenReturn(1L, 2L)
        val result = repository.invoke<List<Long>>("test", listOf("test1", "test2"))
        Assertions.assertThat(result).containsExactly(1L, 2L)
        verify(executor.mockConnection).prepareStatement("INSERT INTO test(value) VALUES (?)", Statement.RETURN_GENERATED_KEYS)
        verify(executor.preparedStatement).executeLargeBatch()
        verify(executor.preparedStatement).generatedKeys
    }

    @Test
    fun testFinalResultSetMapper() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                @Mapping(TestResultMapper::class)
                fun test(): Int
            }
            
            """.trimIndent(), """
            class TestResultMapper : JdbcResultSetMapper<Int> {
                override fun apply(rs: ResultSet): Int? {
                  return 42
                }
            }
            
            """.trimIndent()
        )
        val result = repository.invoke<Int>("test")
        Assertions.assertThat(result).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
    }

    @Test
    fun testNonFinalFinalResultSetMapper() {
        val repository = compile(
            listOf(newGenerated("TestResultMapper")), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                @Mapping(TestResultMapper::class)
                fun test(): Int
            }
            
            """.trimIndent(), """
            open class TestResultMapper : JdbcResultSetMapper<Int> {
                override fun apply(rs: ResultSet): Int? {
                  return 42
                }
            }
            
            """.trimIndent()
        )
        val result = repository.invoke<Int>("test")
        Assertions.assertThat(result).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
    }

    @Test
    fun testOneWithFinalRowMapper() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper::class)
                fun test(): Int?
            }
            
            """.trimIndent(), """
            class TestRowMapper : JdbcRowMapper<Int> {
                override fun apply(rs: ResultSet): Int? {
                  return 42
                }
            }
            
            """.trimIndent()
        )
        whenever(executor.resultSet.next()).thenReturn(true, false)
        var result = repository.invoke<Int>("test")
        Assertions.assertThat(result).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
        executor.reset()
        whenever(executor.resultSet.next()).thenReturn(false, false)
        result = repository.invoke<Int>("test")
        Assertions.assertThat(result).isNull()
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
    }

    @Test
    fun testOneWithNonFinalRowMapper() {
        val repository = compile(
            listOf(newGenerated("TestRowMapper")), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper::class)
                fun test(): Int?
            }
            
            """.trimIndent(), """
            open class TestRowMapper : JdbcRowMapper<Int> {
                override fun apply(rs: ResultSet): Int? {
                  return 42
                }
            }
            
            """.trimIndent()
        )
        whenever(executor.resultSet.next()).thenReturn(true, false)
        var result = repository.invoke<Int>("test")
        Assertions.assertThat(result).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
        executor.reset()
        whenever(executor.resultSet.next()).thenReturn(false, false)
        result = repository.invoke<Int>("test")
        Assertions.assertThat(result).isNull()
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
    }

    @Test
    fun testListWithFinalRowMapper() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper::class)
                fun test(): List<Int>
            }
            
            """.trimIndent(), """
            class TestRowMapper : JdbcRowMapper<Int> {
                override fun apply(rs: ResultSet): Int? {
                  return 42
                }
            }
            
            """.trimIndent()
        )
        whenever(executor.resultSet.next()).thenReturn(true, true, false)
        val result = repository.invoke<List<Int>>("test")
        Assertions.assertThat(result).contains(42, 42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
    }

    @Test
    fun testListWithNonFinalRowMapper() {
        val repository = compile(
            listOf(newGenerated("TestRowMapper")), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper::class)
                fun test(): List<Int>
            }
            
            """.trimIndent(), """
            open class TestRowMapper : JdbcRowMapper<Int> {
                override fun apply(rs: ResultSet): Int? {
                  return 42
                }
            }
            
            """.trimIndent()
        )
        whenever(executor.resultSet.next()).thenReturn(true, true, false)
        val result = repository.invoke<List<Int>>("test")
        Assertions.assertThat(result).contains(42, 42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
        executor.reset()
    }

    @Test
    fun testMultipleMethodsWithSameReturnType() {
        val mapper = Mockito.mock(JdbcResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                fun test1(): Int
                @Query("SELECT count(*) FROM test")
                fun test2(): Int
                @Query("SELECT count(*) FROM test")
                fun test3(): Int
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testMultipleMethodsWithSameMapper() {
        val repository = compile(
            listOf(newGenerated("TestRowMapper")), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper::class)
                fun test1(): Int
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper::class)
                fun test2(): Int
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper::class)
                fun test3(): Int
            }
            
            """.trimIndent(), """
            open class TestRowMapper : JdbcRowMapper<Int> {
                override fun apply(row: ResultSet): Int {
                  return 42;
                }
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testMethodsWithSameReturnTypeAndDifferentRowMappers() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT 1")
                @Mapping(RowMapper1::class)
                fun test1(): List<Int>

                @Query("SELECT 2")
                @Mapping(RowMapper2::class)
                fun test2(): List<Int>

                @Query("SELECT 3")
                @Mapping(RowMapper1::class)
                fun test3(): List<Int>
            }
            """.trimIndent(), """
            class RowMapper1 : JdbcRowMapper<Int> {
                override fun apply(rs: ResultSet): Int = 1
            }
            """.trimIndent(), """
            class RowMapper2 : JdbcRowMapper<Int> {
                override fun apply(rs: ResultSet): Int = 2
            }
            """.trimIndent()
        )
        whenever(executor.resultSet.next()).thenReturn(true, false, true, false, true, false)

        Assertions.assertThat(repository.invoke<Any>("test1")).isEqualTo(listOf(1))
        Assertions.assertThat(repository.invoke<Any>("test2")).isEqualTo(listOf(2))
        Assertions.assertThat(repository.invoke<Any>("test3")).isEqualTo(listOf(1))
        Assertions.assertThat(repository.objectClass.java.declaredFields.filter { it.type == JdbcResultSetMapper::class.java }).hasSize(2)
    }

    @Test
    fun testMethodsWithSameReturnTypeWithAndWithoutRowMapper() {
        val intMapper = Mockito.mock(JdbcResultSetMapper::class.java)
        val longMapper = Mockito.mock(JdbcResultSetMapper::class.java)
        whenever(intMapper.apply(any())).thenReturn(listOf(0))
        whenever(longMapper.apply(any())).thenReturn(listOf(0L))
        val repository = compile(
            listOf(intMapper, longMapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT 1")
                fun test1(): List<Int>

                @Query("SELECT 2")
                @Mapping(RowMapper1::class)
                fun test2(): List<Int>

                @Query("SELECT 3")
                @Mapping(RowMapper2::class)
                fun test3(): List<Long>

                @Query("SELECT 4")
                fun test4(): List<Long>
            }
            """.trimIndent(), """
            class RowMapper1 : JdbcRowMapper<Int> {
                override fun apply(rs: ResultSet): Int = 1
            }
            """.trimIndent(), """
            class RowMapper2 : JdbcRowMapper<Long> {
                override fun apply(rs: ResultSet): Long = 2L
            }
            """.trimIndent()
        )
        whenever(executor.resultSet.next()).thenReturn(true, false, true, false)

        Assertions.assertThat(repository.invoke<Any>("test1")).isEqualTo(listOf(0))
        Assertions.assertThat(repository.invoke<Any>("test2")).isEqualTo(listOf(1))
        Assertions.assertThat(repository.invoke<Any>("test3")).isEqualTo(listOf(2L))
        Assertions.assertThat(repository.invoke<Any>("test4")).isEqualTo(listOf(0L))
    }

    @Test
    fun testMethodsWithSameName() {
        val mapper1 = Mockito.mock(JdbcResultSetMapper::class.java)
        val mapper2 = Mockito.mock(JdbcResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper1, mapper2), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Query("SELECT count(*) FROM test WHERE test = :test")
                fun test1(test: Int): Int
                @Query("SELECT count(*) FROM test WHERE test = :test")
                fun test1(test: Long): Int
                @Query("SELECT count(*) FROM test WHERE test = :test")
                fun test1(test: String): Long
            }
            
            """.trimIndent()
        )
    }

    @Test
    fun testTaggedResult() {
        val mapper = Mockito.mock(JdbcResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : JdbcRepository {
                @Tag(TestRepository::class)
                @Query("SELECT count(*) FROM test")
                fun test(): Int
            }
            
            """.trimIndent()
        )
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(42)
        val result = repository.invoke<Any>("test")
        Assertions.assertThat(result).isEqualTo(42)
        verify(executor.mockConnection).prepareStatement("SELECT count(*) FROM test")
        verify(executor.preparedStatement).executeQuery()
        verify(mapper).apply(executor.resultSet)

        val mapperConstructorParameter = repository.objectClass.constructors.first().parameters[1]
        Assertions.assertThat(mapperConstructorParameter.type.jvmErasure).isEqualTo(JdbcResultSetMapper::class)
        val tag = mapperConstructorParameter.findAnnotations(Tag::class).first()
        Assertions.assertThat(tag).isNotNull()
        Assertions.assertThat(tag.value.java).isEqualTo(loadClass("TestRepository"))
    }
}
