package io.koraframework.database.common.annotation.processor.cassandra;

import com.datastax.oss.driver.api.core.cql.AsyncResultSet;
import com.datastax.oss.driver.api.core.cql.ColumnDefinitions;
import com.datastax.oss.driver.api.core.cql.ResultSet;
import com.datastax.oss.driver.api.core.cql.Row;
import io.koraframework.annotation.processor.common.AbstractAnnotationProcessorTest;
import io.koraframework.database.annotation.processor.cassandra.CassandraEntityAnnotationProcessor;
import io.koraframework.database.cassandra.mapper.result.CassandraAsyncResultSetMapper;
import io.koraframework.database.cassandra.mapper.result.CassandraResultSetMapper;
import io.koraframework.database.cassandra.mapper.result.CassandraRowMapper;
import io.koraframework.kora.app.annotation.processor.KoraAppProcessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

public class CassandraExtensionTest extends AbstractAnnotationProcessorTest {
    @Override
    protected String commonImports() {
        return super.commonImports() + """
            import io.koraframework.database.cassandra.annotation.EntityCassandra;
            import io.koraframework.database.cassandra.mapper.result.*;
            import io.koraframework.database.common.annotation.*;
            import java.util.List;
            """;
    }

    @Test
    void testEntityRowMapper() {
        compile(List.of(new KoraAppProcessor(), new CassandraEntityAnnotationProcessor()), """
            @io.koraframework.common.annotation.KoraApp
            public interface TestApp extends io.koraframework.database.cassandra.CassandraMapperModule{
              @Root
              default String root(CassandraRowMapper<TestRecord> r) {return "";}
            }
            """, """
            @io.koraframework.database.cassandra.annotation.EntityCassandra
            public record TestRecord(int value) {}
            """);

        compileResult.assertSuccess();
        assertThat(compileResult.loadClass("$TestRecord_CassandraRowMapper"))
            .isNotNull()
            .isFinal()
            .matches(doesImplement(CassandraRowMapper.class));
    }

    @Test
    public void testEntityListResultSetMapper() throws NoSuchMethodException, InvocationTargetException, InstantiationException, IllegalAccessException {
        compile(List.of(new KoraAppProcessor(), new CassandraEntityAnnotationProcessor()), """
            @io.koraframework.common.annotation.KoraApp
            public interface TestApp extends io.koraframework.database.cassandra.CassandraMapperModule {
            
              @Root
              default String root(CassandraResultSetMapper<java.util.List<TestRecord>> r) {return "";}
            }
            """, """
            @io.koraframework.database.cassandra.annotation.EntityCassandra
            public record TestRecord(int value) {}
            """);

        compileResult.assertSuccess();
        var listMapper = compileResult.loadClass("$TestRecord_ListCassandraResultSetMapper");
        assertThat(listMapper)
            .isNotNull()
            .isFinal()
            .matches(doesImplement(CassandraResultSetMapper.class));

        var columnDefinition = Mockito.mock(ColumnDefinitions.class);
        var rs = Mockito.mock(ResultSet.class);
        @SuppressWarnings("unchecked")
        var mapper = (CassandraResultSetMapper<List<?>>) listMapper.getConstructor().newInstance();

        when(rs.getColumnDefinitions()).thenReturn(columnDefinition);
        when(columnDefinition.firstIndexOf("value")).thenReturn(0);

        var row = Mockito.mock(Row.class);

        when(rs.iterator()).thenReturn(List.of(row, row).iterator());
        var result = mapper.apply(rs);
        assertThat(result).hasSize(2);

        when(columnDefinition.firstIndexOf("value")).thenReturn(0);
        verify(row, times(2)).getInt(0);
    }

    @Test
    public void testEntitySingleResultSetMapper() {
        compile(List.of(new KoraAppProcessor(), new CassandraEntityAnnotationProcessor()), """
            @io.koraframework.common.annotation.KoraApp
            public interface TestApp extends io.koraframework.database.cassandra.CassandraMapperModule {
              @Root
              default String root(CassandraResultSetMapper<TestRecord> r) {return "";}
            }
            """, """
            @io.koraframework.database.cassandra.annotation.EntityCassandra
            public record TestRecord(int value) {}
            """);

        compileResult.assertSuccess();
        assertThat(compileResult.loadClass("$TestRecord_CassandraResultSetMapper"))
            .isNotNull()
            .isFinal()
            .matches(doesImplement(CassandraResultSetMapper.class));
    }

    @Test
    public void testListAsyncResultSetMapper() {
        compile(List.of(new KoraAppProcessor(), new CassandraEntityAnnotationProcessor()), """
            @io.koraframework.common.annotation.KoraApp
            public interface TestApp extends io.koraframework.database.cassandra.CassandraMapperModule {
              @Root
              default String root(CassandraAsyncResultSetMapper<java.util.List<TestRecord>> r) {return "";}
            }
            """, """
            @io.koraframework.database.cassandra.annotation.EntityCassandra
            public record TestRecord(int value) {}
            """);

        compileResult.assertSuccess();
        assertThat(compileResult.loadClass("$TestRecord_CassandraRowMapper"))
            .isNotNull()
            .isFinal()
            .matches(doesImplement(CassandraRowMapper.class));
    }

    @Test
    public void testOneToManyMappersAggregateRows() throws Exception {
        compile(List.of(new KoraAppProcessor(), new CassandraEntityAnnotationProcessor()), """
            @KoraApp
            public interface TestApp extends io.koraframework.database.cassandra.CassandraMapperModule {
              @Root
              default Mappers mappers(CassandraResultSetMapper<List<UserOrders>> list,
                                      CassandraResultSetMapper<UserOrders> single,
                                      CassandraAsyncResultSetMapper<List<UserOrders>> asyncList,
                                      CassandraAsyncResultSetMapper<UserOrders> asyncSingle) {
                return new Mappers(list, single, asyncList, asyncSingle);
              }
            }
            """, """
            public record Mappers(CassandraResultSetMapper<List<UserOrders>> list,
                                  CassandraResultSetMapper<UserOrders> single,
                                  CassandraAsyncResultSetMapper<List<UserOrders>> asyncList,
                                  CassandraAsyncResultSetMapper<UserOrders> asyncSingle) {}
            """, """
            @EntityCassandra
            public record UserOrders(@Id String id, @Embedded("o_") List<Order> orders) {}
            """, """
            public record Order(@Id String id, @Nullable String number) {}
            """);
        compileResult.assertSuccess();

        var mappers = loadGraph("TestApp").findByType(compileResult.loadClass("Mappers"));
        CassandraResultSetMapper<List<?>> list = invokeAndCast(mappers, "list");
        CassandraResultSetMapper<?> single = invokeAndCast(mappers, "single");
        CassandraAsyncResultSetMapper<List<?>> asyncList = invokeAndCast(mappers, "asyncList");
        CassandraAsyncResultSetMapper<?> asyncSingle = invokeAndCast(mappers, "asyncSingle");

        var columns = columns("id", "o_id", "o_number");
        var changedColumns = columns("o_id", "id", "o_number");
        var page1 = List.of(row(columns, "u1", "o1", "n1"), row(columns, "u2", null, null));
        var page2 = List.of(row(changedColumns, "o2", "u1", null));
        var rows = Stream.concat(page1.stream(), page2.stream()).toList();
        var user1 = "UserOrders[id=u1, orders=[Order[id=o1, number=n1], Order[id=o2, number=null]]]";
        var user2 = "UserOrders[id=u2, orders=[]]";

        assertThat(list.apply(resultSet(rows))).extracting(Object::toString).containsExactly(user1, user2);
        assertThat(single.apply(resultSet(rows))).hasToString(user1);
        assertThat(asyncList.apply(asyncResultSet(page1, asyncResultSet(page2, null))).toCompletableFuture().get()).extracting(Object::toString).containsExactly(user1, user2);
        assertThat((Object) asyncSingle.apply(asyncResultSet(page1, asyncResultSet(page2, null))).toCompletableFuture().get()).hasToString(user1);

        assertThat(list.apply(resultSet(List.of()))).isEmpty();
        assertThat(single.apply(resultSet(List.of()))).isNull();
        assertThat(asyncList.apply(asyncResultSet(List.of(), null)).toCompletableFuture().get()).isEmpty();
        assertThat((Object) asyncSingle.apply(asyncResultSet(List.of(), null)).toCompletableFuture().get()).isNull();
    }

    @Test
    public void testOneToManyMapperGroupsByEmbeddedId() {
        compile(List.of(new CassandraEntityAnnotationProcessor()), """
            @EntityCassandra
            public record UserOrders(@Id @Embedded UserKey key, @Embedded("o_") List<Order> orders) {}
            """, """
            public record UserKey(String tenant, String id) {}
            """, """
            public record Order(String number) {}
            """);
        compileResult.assertSuccess();

        var mapper = (CassandraResultSetMapper<?>) newObject("$UserOrders_ListCassandraResultSetMapper");
        var columns = columns("tenant", "id", "o_number");

        assertThat((Object) mapper.apply(resultSet(List.of(row(columns, "t1", "u1", "n1"), row(columns, "t2", "u1", "n2"), row(columns, "t1", "u1", "n3")))))
            .hasToString("[UserOrders[key=UserKey[tenant=t1, id=u1], orders=[Order[number=n1], Order[number=n3]]], UserOrders[key=UserKey[tenant=t2, id=u1], orders=[Order[number=n2]]]]");
    }

    @Test
    public void testOneToManyMapperGroupsByIdInsideEmbeddedId() {
        compile(List.of(new CassandraEntityAnnotationProcessor()), """
            @EntityCassandra
            public record UserOrders(@Id @Embedded("u_") User user, @Embedded("o_") List<Order> orders) {}
            """, """
            public record User(@Id String id, String name) {}
            """, """
            public record Order(String number) {}
            """);
        compileResult.assertSuccess();

        var mapper = (CassandraResultSetMapper<?>) newObject("$UserOrders_ListCassandraResultSetMapper");
        var columns = columns("u_id", "u_name", "o_number");

        assertThat((Object) mapper.apply(resultSet(List.of(row(columns, "u1", "old name", "n1"), row(columns, "u1", "new name", "n2")))))
            .hasToString("[UserOrders[user=User[id=u1, name=old name], orders=[Order[number=n1], Order[number=n2]]]]");
    }

    @Test
    public void testOneToManyMapperRejectsNullIdFromColumnMapper() {
        compile(List.of(new CassandraEntityAnnotationProcessor()), """
            @EntityCassandra
            public record RegionOrders(@Id @Mapping(RegionMapper.class) Region region, @Embedded("o_") List<Order> orders) {}
            """, """
            public enum Region { EU }
            """, """
            public final class RegionMapper implements CassandraRowColumnMapper<Region> {
              @Override
              public Region apply(com.datastax.oss.driver.api.core.data.GettableByName row, int index) { return null; }
            }
            """, """
            public record Order(String number) {}
            """);
        compileResult.assertSuccess();

        var mapper = (CassandraResultSetMapper<?>) newObject("$RegionOrders_ListCassandraResultSetMapper");
        var columns = columns("region", "o_number");

        assertThatThrownBy(() -> mapper.apply(resultSet(List.of(row(columns, "xx", "n1"), row(columns, "yy", "n2")))))
            .isInstanceOf(NullPointerException.class)
            .hasMessageContaining("region");
    }

    @Test
    public void testAsyncMapperAggregatesRowsOfKotlinEntity() {
        compile(List.of(new KoraAppProcessor()), """
            @KoraApp
            public interface TestApp extends io.koraframework.database.cassandra.CassandraMapperModule {
              default CassandraResultSetMapper<UserOrders> single() { return rs -> null; }

              default CassandraResultSetMapper<List<UserOrders>> list() { return rs -> List.of(); }

              @Root
              default Object root(CassandraAsyncResultSetMapper<List<UserOrders>> asyncList, CassandraAsyncResultSetMapper<UserOrders> asyncSingle) { return new Object(); }
            }
            """, """
            @EntityCassandra
            public final class UserOrders {
              private final List<String> orders;

              public UserOrders(@Embedded("o_") List<String> orders) { this.orders = orders; }

              public List<String> getOrders() { return orders; }
            }
            """);

        compileResult.assertSuccess();
    }

    @Test
    public void testOneToManyMapperRequiresRootId() {
        compile(List.of(new CassandraEntityAnnotationProcessor()), """
            @EntityCassandra
            public record UserOrders(String id, @Embedded("o_") List<Order> orders) {}
            """, """
            public record Order(@Id String id, @Nullable String number) {}
            """);

        assertThat(compileResult.errors()).hasSize(1);
        assertThat(compileResult.errors().get(0).getMessage(Locale.ENGLISH))
            .contains("Invalid Cassandra one-to-many entity mapper")
            .contains("must have an `@Id` column outside the embedded collection");
    }

    @Test
    public void testOneToManyMapperRejectsSeveralCollections() {
        compile(List.of(new CassandraEntityAnnotationProcessor()), """
            @EntityCassandra
            public record UserOrders(@Id String id, @Embedded("o_") List<Order> orders, @Embedded("a_") List<Order> archived) {}
            """, """
            public record Order(@Id String id, @Nullable String number) {}
            """);

        assertThat(compileResult.errors()).hasSize(1);
        assertThat(compileResult.errors().get(0).getMessage(Locale.ENGLISH))
            .contains("`CassandraResultSetMapper<List<UserOrders>>` supports exactly one `@Embedded` collection field, but found 2");
    }

    private static ColumnDefinitions columns(String... names) {
        var columns = Mockito.mock(ColumnDefinitions.class);
        for (int i = 0; i < names.length; i++) {
            when(columns.firstIndexOf(names[i])).thenReturn(i);
        }
        return columns;
    }

    private static Row row(ColumnDefinitions columns, String... values) {
        var row = Mockito.mock(Row.class);
        when(row.firstIndexOf(anyString())).thenAnswer(i -> columns.firstIndexOf(i.<String>getArgument(0)));
        when(row.isNull(anyInt())).thenAnswer(i -> values[i.<Integer>getArgument(0)] == null);
        when(row.getString(anyInt())).thenAnswer(i -> values[i.<Integer>getArgument(0)]);
        return row;
    }

    private static ResultSet resultSet(List<Row> rows) {
        var rs = Mockito.mock(ResultSet.class);
        when(rs.iterator()).thenReturn(rows.iterator());
        return rs;
    }

    private static AsyncResultSet asyncResultSet(List<Row> page, @Nullable AsyncResultSet nextPage) {
        var rs = Mockito.mock(AsyncResultSet.class);
        when(rs.currentPage()).thenReturn(page);
        if (nextPage != null) {
            when(rs.hasMorePages()).thenReturn(true);
            when(rs.fetchNextPage()).thenReturn(CompletableFuture.completedFuture(nextPage));
        }
        return rs;
    }

    private static Predicate<Class<?>> doesImplement(Class<?> anInterface) {
        return aClass -> {
            for (var aClassInterface : aClass.getInterfaces()) {
                if (aClassInterface.equals(anInterface)) {
                    return true;
                }
            }
            return false;
        };
    }
}
