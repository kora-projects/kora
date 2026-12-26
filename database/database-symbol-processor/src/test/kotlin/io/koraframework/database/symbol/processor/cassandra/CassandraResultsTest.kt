package io.koraframework.database.symbol.processor.cassandra

import com.datastax.oss.driver.api.core.cql.Row
import com.datastax.oss.driver.api.core.cql.Statement
import io.koraframework.common.annotation.Tag
import io.koraframework.database.cassandra.mapper.result.CassandraResultSetMapper
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.Mockito.verify
import org.mockito.kotlin.whenever
import kotlin.reflect.full.findAnnotations
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.jvmErasure

class CassandraResultsTest : AbstractCassandraRepositoryTest() {
    @Test
    fun testReturnVoid() {
        val repository = compile(
            listOf<Any>(), """
            @Repository
            interface TestRepository : CassandraRepository {
                @Query("INSERT INTO test(value) VALUES ('value')")
                fun test()
            }
            
            """.trimIndent()
        )
        repository.invoke<Any>("test")
        verify(executor.mockSession).prepare("INSERT INTO test(value) VALUES ('value')")
        verify(executor.mockSession).execute(ArgumentMatchers.any(Statement::class.java))
    }

    @Test
    fun testReturnObject() {
        val mapper = Mockito.mock(CassandraResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : CassandraRepository {
                @Query("SELECT count(*) FROM test")
                fun test(): Int
            }
            
            """.trimIndent()
        )
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(42)
        val result = repository.invoke<Any>("test")
        assertThat(result).isEqualTo(42)
        verify(executor.mockSession).prepare("SELECT count(*) FROM test")
        verify(executor.mockSession).execute(ArgumentMatchers.any(Statement::class.java))
        verify(mapper).apply(executor.resultSet)
        executor.reset()

        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(null)
        assertThatThrownBy { repository.invoke<Any>("test") }.isInstanceOf(NullPointerException::class.java)
    }

    @Test
    fun testReturnNullableObject() {
        val mapper = Mockito.mock(CassandraResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : CassandraRepository {
                @Query("SELECT count(*) FROM test")
                fun test(): Int?
            }
            
            """.trimIndent()
        )
        val mapperType = repository.objectClass.primaryConstructor!!.parameters[1].type
        assertThat(mapperType.jvmErasure.java).isEqualTo(CassandraResultSetMapper::class.java)
        assertThat(mapperType.arguments.first().type?.classifier).isEqualTo(Int::class)
        assertThat(mapperType.arguments.first().type?.isMarkedNullable).isFalse()

        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(42)
        var result = repository.invoke<Any>("test")
        assertThat(result).isEqualTo(42)
        verify(executor.mockSession).prepare("SELECT count(*) FROM test")
        verify(executor.mockSession).execute(ArgumentMatchers.any(Statement::class.java))
        verify(mapper).apply(executor.resultSet)

        executor.reset()
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(null)
        result = repository.invoke<Any>("test")
        assertThat(result).isNull()
        verify(executor.mockSession).prepare("SELECT count(*) FROM test")
        verify(executor.mockSession).execute(ArgumentMatchers.any(Statement::class.java))
    }

    @Test
    fun testMultipleMethodsWithSameReturnType() {
        val mapper = Mockito.mock(CassandraResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : CassandraRepository {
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
            interface TestRepository : CassandraRepository {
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
            open class TestRowMapper : CassandraRowMapper<Int> {
                override fun apply(row: Row): Int {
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
            interface TestRepository : CassandraRepository {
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
            class RowMapper1 : CassandraRowMapper<Int> {
                override fun apply(row: Row): Int = 1
            }
            """.trimIndent(), """
            class RowMapper2 : CassandraRowMapper<Int> {
                override fun apply(row: Row): Int = 2
            }
            """.trimIndent()
        )
        whenever(executor.resultSet.iterator()).thenAnswer { mutableListOf(Mockito.mock(Row::class.java)).iterator() }

        assertThat(repository.invoke<Any>("test1")).isEqualTo(listOf(1))
        assertThat(repository.invoke<Any>("test2")).isEqualTo(listOf(2))
        assertThat(repository.invoke<Any>("test3")).isEqualTo(listOf(1))
        assertThat(repository.objectClass.java.declaredFields.filter { it.type == CassandraResultSetMapper::class.java }).hasSize(2)
    }

    @Test
    fun testMethodsWithSameReturnTypeWithAndWithoutRowMapper() {
        val intMapper = Mockito.mock(CassandraResultSetMapper::class.java)
        val longMapper = Mockito.mock(CassandraResultSetMapper::class.java)
        whenever(intMapper.apply(ArgumentMatchers.any())).thenReturn(listOf(0))
        whenever(longMapper.apply(ArgumentMatchers.any())).thenReturn(listOf(0L))
        val repository = compile(
            listOf(intMapper, longMapper), """
            @Repository
            interface TestRepository : CassandraRepository {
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
            class RowMapper1 : CassandraRowMapper<Int> {
                override fun apply(row: Row): Int = 1
            }
            """.trimIndent(), """
            class RowMapper2 : CassandraRowMapper<Long> {
                override fun apply(row: Row): Long = 2L
            }
            """.trimIndent()
        )
        whenever(executor.resultSet.iterator()).thenAnswer { mutableListOf(Mockito.mock(Row::class.java)).iterator() }

        assertThat(repository.invoke<Any>("test1")).isEqualTo(listOf(0))
        assertThat(repository.invoke<Any>("test2")).isEqualTo(listOf(1))
        assertThat(repository.invoke<Any>("test3")).isEqualTo(listOf(2L))
        assertThat(repository.invoke<Any>("test4")).isEqualTo(listOf(0L))
    }

    @Test
    fun testMethodsWithSameName() {
        val mapper1 = Mockito.mock(CassandraResultSetMapper::class.java)
        val mapper2 = Mockito.mock(CassandraResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper1, mapper2), """
            @Repository
            interface TestRepository : CassandraRepository {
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
        val mapper = Mockito.mock(CassandraResultSetMapper::class.java)
        val repository = compile(
            listOf(mapper), """
            @Repository
            interface TestRepository : CassandraRepository {
                @Query("SELECT count(*) FROM test")
                @Tag(TestRepository::class)
                fun test(): Int
            }
            
            """.trimIndent()
        )
        whenever(mapper.apply(ArgumentMatchers.any())).thenReturn(42)
        val result = repository.invoke<Any>("test")
        assertThat(result).isEqualTo(42)
        verify(executor.mockSession).prepare("SELECT count(*) FROM test")
        verify(executor.mockSession).execute(ArgumentMatchers.any(Statement::class.java))
        verify(mapper).apply(executor.resultSet)

        val mapperConstructorParameter = repository.objectClass.constructors.first().parameters[1]
        assertThat(mapperConstructorParameter.type.jvmErasure).isEqualTo(CassandraResultSetMapper::class)
        val tag = mapperConstructorParameter.findAnnotations(Tag::class).first()
        assertThat(tag).isNotNull()
        assertThat(tag.value.java).isEqualTo(loadClass("TestRepository"))
    }
}
