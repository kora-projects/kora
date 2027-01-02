package io.koraframework.database.symbol.processor.cassandra

import com.datastax.oss.driver.api.core.cql.AsyncResultSet
import com.datastax.oss.driver.api.core.cql.ColumnDefinitions
import com.datastax.oss.driver.api.core.cql.ResultSet
import com.datastax.oss.driver.api.core.cql.Row
import io.koraframework.database.cassandra.mapper.result.CassandraAsyncResultSetMapper
import io.koraframework.database.cassandra.mapper.result.CassandraResultSetMapper
import io.koraframework.database.cassandra.mapper.result.CassandraRowMapper
import io.koraframework.kora.app.ksp.KoraAppProcessorProvider
import io.koraframework.ksp.common.GraphUtil.toGraph
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.*
import java.util.concurrent.CompletableFuture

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
    fun testOneToManyMappersAggregateRows() {
        allWarningsAsErrors = true
        compile0(
            listOf(KoraAppProcessorProvider(), CassandraEntitySymbolProcessorProvider()),
            """
            @KoraApp
            interface Application : CassandraMapperModule

            @Component
            @Root
            class Mappers(
                val list: CassandraResultSetMapper<List<UserOrders>>,
                val single: CassandraResultSetMapper<UserOrders>,
                val asyncList: CassandraAsyncResultSetMapper<List<UserOrders>>,
                val asyncSingle: CassandraAsyncResultSetMapper<UserOrders>
            )

            @EntityCassandra
            data class UserOrders(@field:Id val id: String, @field:Embedded("o_") val orders: List<Order>)

            data class Order(@field:Id val id: String, val number: String?)
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val mappers = loadClass("ApplicationGraph").toGraph().findByType(loadClass("Mappers"))!!
        fun mapper(name: String) = mappers.javaClass.getMethod("get$name").invoke(mappers)
        val list = mapper("List") as CassandraResultSetMapper<*>
        val single = mapper("Single") as CassandraResultSetMapper<*>
        val asyncList = mapper("AsyncList") as CassandraAsyncResultSetMapper<*>
        val asyncSingle = mapper("AsyncSingle") as CassandraAsyncResultSetMapper<*>

        val columns = columns("id", "o_id", "o_number")
        val changedColumns = columns("o_id", "id", "o_number")
        val page1 = listOf(row(columns, "u1", "o1", "n1"), row(columns, "u2", null, null))
        val page2 = listOf(row(changedColumns, "o2", "u1", null))
        val user1 = new("UserOrders", "u1", listOf(new("Order", "o1", "n1"), new("Order", "o2", null)))
        val user2 = new("UserOrders", "u2", listOf<Any>())

        assertThat(list.apply(resultSet(page1 + page2))).isEqualTo(listOf(user1, user2))
        assertThat(single.apply(resultSet(page1 + page2))).isEqualTo(user1)
        assertThat(asyncList.apply(asyncResultSet(page1, page2)).toCompletableFuture().get() as Any).isEqualTo(listOf(user1, user2))
        assertThat(asyncSingle.apply(asyncResultSet(page1, page2)).toCompletableFuture().get() as Any).isEqualTo(user1)

        assertThat(list.apply(resultSet(listOf())) as List<*>).isEmpty()
        assertThat(single.apply(resultSet(listOf()))).isNull()
        assertThat(asyncList.apply(asyncResultSet(listOf())).toCompletableFuture().get() as List<*>).isEmpty()
        assertThat(asyncSingle.apply(asyncResultSet(listOf())).toCompletableFuture().get()).isNull()
    }

    @Test
    fun testOneToManyMapperGroupsByEmbeddedIdIntoPrivateNullableCollection() {
        compile0(
            listOf(CassandraEntitySymbolProcessorProvider()),
            """
            @EntityCassandra
            data class UserOrders(@field:Id @field:Embedded val key: UserKey, @field:Embedded("o_") private val orders: List<Order>?)

            data class UserKey(val tenant: String, val id: String)

            data class Order(val number: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val mapper = newGenerated("\$UserOrders_ListCassandraResultSetMapper").invoke() as CassandraResultSetMapper<*>
        val columns = columns("tenant", "id", "o_number")
        val rows = listOf(row(columns, "t1", "u1", "n1"), row(columns, "t2", "u1", "n2"), row(columns, "t1", "u1", "n3"))

        assertThat(mapper.apply(resultSet(rows))).isEqualTo(
            listOf(
                new("UserOrders", new("UserKey", "t1", "u1"), listOf(new("Order", "n1"), new("Order", "n3"))),
                new("UserOrders", new("UserKey", "t2", "u1"), listOf(new("Order", "n2")))
            )
        )
    }

    @Test
    fun testOneToManyMapperGroupsByIdInsideEmbeddedId() {
        compile0(
            listOf(CassandraEntitySymbolProcessorProvider()),
            """
            @EntityCassandra
            data class UserOrders(@field:Id @field:Embedded("u_") val user: User, @field:Embedded("o_") val orders: List<Order>)

            data class User(@field:Id val id: String, val name: String)

            data class Order(val number: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val mapper = newGenerated("\$UserOrders_ListCassandraResultSetMapper").invoke() as CassandraResultSetMapper<*>
        val columns = columns("u_id", "u_name", "o_number")
        val rows = listOf(row(columns, "u1", "old name", "n1"), row(columns, "u1", "new name", "n2"))

        assertThat(mapper.apply(resultSet(rows))).isEqualTo(
            listOf(new("UserOrders", new("User", "u1", "old name"), listOf(new("Order", "n1"), new("Order", "n2"))))
        )
    }

    @Test
    fun testOneToManyMapperInitializesEntityWithAllChildren() {
        compile0(
            listOf(CassandraEntitySymbolProcessorProvider()),
            """
            @EntityCassandra
            data class UserOrders(@field:Id val id: String, @field:Embedded("o_") var orders: List<Order>) {
                val orderCount = orders.size

                init {
                    orders = orders.reversed()
                }
            }

            data class Order(val number: String)
            """.trimIndent()
        )
        compileResult.assertSuccess()

        val mapper = newGenerated("\$UserOrders_CassandraResultSetMapper").invoke() as CassandraResultSetMapper<*>
        val columns = columns("id", "o_number")
        val user = mapper.apply(resultSet(listOf(row(columns, "u1", "n1"), row(columns, "u1", "n2"))))!!

        assertThat(user.javaClass.getMethod("getOrderCount").invoke(user)).isEqualTo(2)
        assertThat(user.javaClass.getMethod("getOrders").invoke(user)).isEqualTo(listOf(new("Order", "n2"), new("Order", "n1")))
    }

    @Test
    fun testAsyncMapperAggregatesRowsOfJavaEntity() {
        compile0(
            listOf(KoraAppProcessorProvider()),
            listOf(
                """
                import io.koraframework.database.cassandra.annotation.EntityCassandra;
                import io.koraframework.database.common.annotation.*;

                @EntityCassandra
                public record UserOrders(@Id String id, @Embedded("o_") java.util.List<String> orders) {}
                """.trimIndent()
            ),
            """
            @KoraApp
            interface Application : CassandraMapperModule {
                fun single() = CassandraResultSetMapper<UserOrders> { null }

                fun list() = CassandraResultSetMapper<List<UserOrders>> { listOf() }

                @Root
                fun root(asyncList: CassandraAsyncResultSetMapper<List<UserOrders>>, asyncSingle: CassandraAsyncResultSetMapper<UserOrders>) = Any()
            }
            """.trimIndent()
        )

        compileResult.assertSuccess()
    }

    @Test
    fun testOneToManyMapperRequiresRootId() {
        compile0(
            listOf(CassandraEntitySymbolProcessorProvider()),
            """
            @EntityCassandra
            data class UserOrders(val id: String, @field:Embedded("o_") val orders: List<Order>)

            data class Order(@field:Id val id: String, val number: String?)
            """.trimIndent()
        )

        val messages = compileResult.assertFailure().messages
        assertThat(messages).anyMatch { it.contains("Invalid Cassandra one-to-many entity mapper") }
        assertThat(messages).anyMatch { it.contains("must have an `@Id` column outside the embedded collection") }
    }

    @Test
    fun testOneToManyMapperRejectsSeveralCollections() {
        compile0(
            listOf(CassandraEntitySymbolProcessorProvider()),
            """
            @EntityCassandra
            data class UserOrders(@field:Id val id: String, @field:Embedded("o_") val orders: List<Order>, @field:Embedded("a_") val archived: List<Order>)

            data class Order(@field:Id val id: String, val number: String?)
            """.trimIndent()
        )

        val messages = compileResult.assertFailure().messages
        assertThat(messages).anyMatch { it.contains("`CassandraResultSetMapper<List<UserOrders>>` supports exactly one `@Embedded` collection field, but found 2") }
    }

    private fun columns(vararg names: String): ColumnDefinitions {
        val columns = mock<ColumnDefinitions>()
        names.forEachIndexed { i, name -> whenever(columns.firstIndexOf(name)).thenReturn(i) }
        return columns
    }

    private fun row(columns: ColumnDefinitions, vararg values: String?): Row {
        val row = mock<Row>()
        whenever(row.columnDefinitions).thenReturn(columns)
        whenever(row.isNull(any<Int>())).thenAnswer { values[it.getArgument(0)] == null }
        whenever(row.getString(any<Int>())).thenAnswer { values[it.getArgument(0)] }
        return row
    }

    private fun resultSet(rows: List<Row>): ResultSet {
        val rs = mock<ResultSet>()
        whenever(rs.iterator()).thenReturn(rows.toMutableList().iterator())
        return rs
    }

    private fun asyncResultSet(page: List<Row>, nextPage: List<Row>? = null): AsyncResultSet {
        val rs = mock<AsyncResultSet>()
        whenever(rs.currentPage()).thenReturn(page)
        if (nextPage != null) {
            val next = asyncResultSet(nextPage)
            whenever(rs.hasMorePages()).thenReturn(true)
            whenever(rs.fetchNextPage()).thenReturn(CompletableFuture.completedFuture(next))
        }
        return rs
    }
}
