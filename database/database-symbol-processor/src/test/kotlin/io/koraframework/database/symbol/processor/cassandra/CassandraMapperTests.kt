package io.koraframework.database.symbol.processor.cassandra

import com.datastax.oss.driver.api.core.cql.AsyncResultSet
import com.datastax.oss.driver.api.core.cql.BoundStatementBuilder
import com.datastax.oss.driver.api.core.cql.ColumnDefinitions
import com.datastax.oss.driver.api.core.cql.ResultSet
import com.datastax.oss.driver.api.core.cql.Row
import com.datastax.oss.driver.api.core.data.UdtValue
import com.datastax.oss.driver.api.core.type.DataTypes
import com.datastax.oss.driver.internal.core.type.UserDefinedTypeBuilder
import io.koraframework.database.cassandra.mapper.parameter.CassandraParameterColumnMapper
import io.koraframework.database.cassandra.mapper.result.CassandraAsyncResultSetMapper
import io.koraframework.database.cassandra.mapper.result.CassandraResultSetMapper
import io.koraframework.database.cassandra.mapper.result.CassandraRowColumnMapper
import io.koraframework.database.cassandra.mapper.result.CassandraRowMapper
import io.koraframework.database.symbol.processor.cassandra.udt.CassandraUdtSymbolProcessorProvider
import io.koraframework.kora.app.ksp.KoraAppProcessorProvider
import io.koraframework.ksp.common.GraphUtil.toGraph
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.*

class CassandraMapperTests : AbstractCassandraRepositoryTest() {

    @Test
    fun testRowMapperGenerated() {
        compile0(
            listOf(CassandraEntitySymbolProcessorProvider()),
            """
            @EntityCassandra
            data class TestRow(val f1: String, @field:Column("some_f2") val f2: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val mapper = newGenerated("\$TestRow_CassandraRowMapper").invoke() as CassandraRowMapper<*>
        assertThat(mapper).isInstanceOf(CassandraRowMapper::class.java)

        val row = mock<Row>()
        val cd = mock<ColumnDefinitions>()
        whenever(row.columnDefinitions).thenReturn(cd)
        whenever(cd.firstIndexOf("f1")).thenReturn(1)
        whenever(cd.firstIndexOf("some_f2")).thenReturn(2)
        whenever(row.getString(1)).thenReturn("test1")
        whenever(row.getString(2)).thenReturn("test2")
        val expected = newObject("TestRow", "test1", "test2").objectInstance

        val o1 = mapper.apply(row)
        assertThat(o1).isEqualTo(expected)
        verify(row).getString(1)
        verify(row).getString(2)
    }

    @Test
    fun testResultSetMapperGenerated() {
        compile0(
            listOf(CassandraEntitySymbolProcessorProvider()),
            """
            @EntityCassandra
            data class TestRow(val f1: String, @field:Column("some_f2") val f2: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val mapper = newGenerated("\$TestRow_CassandraResultSetMapper").invoke() as CassandraResultSetMapper<*>
        assertThat(mapper).isInstanceOf(CassandraResultSetMapper::class.java)

        val rs = mock<ResultSet>()
        val it = mock<MutableIterator<Row>>()
        whenever(rs.iterator()).thenReturn(it)
        whenever(it.hasNext()).thenReturn(true, false)
        val row = mock<Row>()
        val cd = mock<ColumnDefinitions>()
        whenever(rs.columnDefinitions).thenReturn(cd)
        whenever(it.next()).thenReturn(row)
        whenever(cd.firstIndexOf("f1")).thenReturn(1)
        whenever(cd.firstIndexOf("some_f2")).thenReturn(2)
        whenever(row.getString(1)).thenReturn("test1")
        whenever(row.getString(2)).thenReturn("test2")
        val expected = newObject("TestRow", "test1", "test2").objectInstance

        val o1 = mapper.apply(rs)
        assertThat(o1).isEqualTo(expected)
        verify(row).getString(1)
        verify(row).getString(2)
    }

    @Test
    fun testListResultSetMapperGenerated() {
        compile0(
            listOf(CassandraEntitySymbolProcessorProvider()),
            """
            @EntityCassandra
            data class TestRow(val f1: String, @field:Column("some_f2") val f2: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val mapper = newGenerated("\$TestRow_ListCassandraResultSetMapper").invoke() as CassandraResultSetMapper<*>
        assertThat(mapper).isInstanceOf(CassandraResultSetMapper::class.java)

        val rs = mock<ResultSet>()
        val it = mock<MutableIterator<Row>>()
        whenever(rs.iterator()).thenReturn(it)
        whenever(rs.availableWithoutFetching).thenReturn(2)
        whenever(it.hasNext()).thenReturn(true, true, true, false)
        val row = mock<Row>()
        val cd = mock<ColumnDefinitions>()
        whenever(rs.columnDefinitions).thenReturn(cd)
        whenever(it.next()).thenReturn(row, row)
        whenever(cd.firstIndexOf("f1")).thenReturn(1)
        whenever(cd.firstIndexOf("some_f2")).thenReturn(2)
        whenever(row.getString(1)).thenReturn("test1")
        whenever(row.getString(2)).thenReturn("test2")
        val expected1 = newObject("TestRow", "test1", "test2").objectInstance
        val expected2 = newObject("TestRow", "test1", "test2").objectInstance
        val expected = listOf(expected1, expected2)

        val o1 = mapper.apply(rs)
        assertThat(o1).isEqualTo(expected)
        verify(it, times(2)).next()
        verify(row, times(2)).getString(1)
        verify(row, times(2)).getString(2)
        reset(rs)
        reset(it)

        whenever(rs.iterator()).thenReturn(it)
        whenever(it.hasNext()).thenReturn(false)
        val o2 = mapper.apply(rs)
        assertThat(o2 as List<*>).isEmpty()

        verify(rs).iterator()
        verify(it).hasNext()
        verifyNoMoreInteractions(rs)
        verifyNoMoreInteractions(it)
    }

    @Test
    fun testMutableListMappers() {
        allWarningsAsErrors = true
        compile0(
            listOf(KoraAppProcessorProvider(), CassandraEntitySymbolProcessorProvider(), CassandraUdtSymbolProcessorProvider()),
            """
            @KoraApp
            interface Application : CassandraMapperModule {
                @Root
                fun mappers(
                    result: CassandraResultSetMapper<MutableList<TestEntity>>,
                    asyncResult: CassandraAsyncResultSetMapper<MutableList<TestEntity>>,
                    column: CassandraRowColumnMapper<MutableList<TestUdt>>,
                    parameter: CassandraParameterColumnMapper<MutableList<TestUdt>>
                ) = Mappers(result, asyncResult, column, parameter)
            }

            class Mappers(
                val result: CassandraResultSetMapper<MutableList<TestEntity>>,
                val asyncResult: CassandraAsyncResultSetMapper<MutableList<TestEntity>>,
                val column: CassandraRowColumnMapper<MutableList<TestUdt>>,
                val parameter: CassandraParameterColumnMapper<MutableList<TestUdt>>
            )

            @EntityCassandra
            data class TestEntity(val value: String)

            @UDT
            data class TestUdt(val value: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val mappers = loadClass("ApplicationGraph").toGraph().findByType(loadClass("Mappers"))!!
        fun mapper(name: String) = mappers.javaClass.getMethod("get$name").invoke(mappers)

        val row = mock<Row>()
        val columns = mock<ColumnDefinitions>()
        whenever(row.columnDefinitions).thenReturn(columns)
        whenever(row.getString(0)).thenReturn("a")
        val resultSet = mock<ResultSet>()
        whenever(resultSet.iterator()).thenReturn(mutableListOf(row).iterator())
        whenever(resultSet.columnDefinitions).thenReturn(columns)
        val result = (mapper("Result") as CassandraResultSetMapper<MutableList<Any>>).apply(resultSet)!!
        assertThat(result).containsExactly(new("TestEntity", "a"))
        result.add("added")
        assertThat(result).hasSize(2)

        val asyncResultSet = mock<AsyncResultSet>()
        whenever(asyncResultSet.currentPage()).thenReturn(listOf(row))
        val asyncResult = (mapper("AsyncResult") as CassandraAsyncResultSetMapper<MutableList<Any>>).apply(asyncResultSet).toCompletableFuture().join()
        assertThat(asyncResult).containsExactly(new("TestEntity", "a"))
        asyncResult.add("added")
        assertThat(asyncResult).hasSize(2)

        val udt = UserDefinedTypeBuilder("test", "test_udt").withField("value", DataTypes.TEXT).build()
        val udtValues = listOf(udt.newValue("a"))
        whenever(row.getType(1)).thenReturn(DataTypes.listOf(udt))
        whenever(row.getList(1, UdtValue::class.java)).thenReturn(udtValues)
        val column = (mapper("Column") as CassandraRowColumnMapper<MutableList<Any>>).apply(row, 1)!!
        assertThat(column).containsExactly(new("TestUdt", "a"))

        val statement = mock<BoundStatementBuilder>()
        whenever(statement.getType(1)).thenReturn(DataTypes.listOf(udt))
        (mapper("Parameter") as CassandraParameterColumnMapper<MutableList<Any>>).apply(statement, 1, column)
        verify(statement).setList(1, udtValues, UdtValue::class.java)
        column.add("added")
        assertThat(column).hasSize(2)
    }
}
