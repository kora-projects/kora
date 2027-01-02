package io.koraframework.database.cassandra;

import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import io.koraframework.database.cassandra.mapper.result.CassandraAsyncResultSetMapper;
import io.koraframework.database.cassandra.mapper.result.CassandraRowMapper;
import io.koraframework.test.cassandra.CassandraParams;
import io.koraframework.test.cassandra.CassandraTestContainer;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;

@ExtendWith(CassandraTestContainer.class)
class CassandraQueryExecutorTest {

    @Test
    void testCassandraQuery(CassandraParams params) {
        params.execute("create table test_table_query(id int, value varchar, status varchar, primary key (id));\n");
        params.execute("insert into test_table_query(id, value, status) values (1,'test1','active');\n");
        params.execute("insert into test_table_query(id, value, status) values (2,'test2','archived');\n");

        record Entity(Integer id, String value) {}

        CassandraTestUtils.withDb(params, db -> {
            var status = "active";
            var query = CassandraQuery.named()
                .cql("SELECT id, value FROM test_table_query WHERE id = :id")
                .cqlIf(" AND status = :status", status != null)
                .bindIf("status", status, status != null)
                .cql(" ALLOW FILTERING")
                .bind("id", 1)
                .build();
            CassandraRowMapper<Entity> mapper = row -> {
                var __id = row.isNull("id") ? null : row.getInt("id");
                var __value = row.getString("value");
                return new Entity(__id, __value);
            };

            var result = db.queryList(query, mapper);

            Assertions.assertThat(result)
                .hasSize(1)
                .first()
                .isEqualTo(new Entity(1, "test1"));

            var one = db.queryOne(
                CassandraQuery.named()
                    .cql("SELECT id, value FROM test_table_query WHERE id = :id")
                    .bind("id", 1)
                    .build(),
                mapper
            );
            Assertions.assertThat(one).isEqualTo(new Entity(1, "test1"));

            var optional = db.queryOptional(
                CassandraQuery.named()
                    .cql("SELECT id, value FROM test_table_query WHERE id = :id")
                    .bind("id", 999)
                    .build(),
                mapper
            );
            Assertions.assertThat(optional).isEmpty();
        });
    }

    @Test
    void testCassandraQueryBindIn(CassandraParams params) {
        params.execute("create table test_table_query_in(id int, value varchar, primary key (id));\n");
        params.execute("insert into test_table_query_in(id, value) values (1,'test1');\n");
        params.execute("insert into test_table_query_in(id, value) values (2,'test2');\n");
        params.execute("insert into test_table_query_in(id, value) values (3,'test3');\n");

        record Entity(Integer id, String value) {}

        CassandraTestUtils.withDb(params, db -> {
            var query = CassandraQuery.named()
                .cql("SELECT id, value FROM test_table_query_in WHERE id IN (:ids)")
                .bindIn("ids", List.of(1, 3))
                .build();
            CassandraRowMapper<Entity> mapper = row -> new Entity(
                row.isNull("id") ? null : row.getInt("id"),
                row.getString("value")
            );

            var result = db.queryList(query, mapper);

            Assertions.assertThat(result)
                .containsExactlyInAnyOrder(new Entity(1, "test1"), new Entity(3, "test3"));
        });
    }

    @Test
    void testAsyncResultSetMapperReadsAllPages(CassandraParams params) {
        params.execute("create table test_table_pages(id int, value int, primary key (id, value));\n");
        for (int i = 0; i < 5; i++) {
            params.execute("insert into test_table_pages(id, value) values (1, " + i + ");\n");
        }

        CassandraTestUtils.withDb(params, db -> {
            var mapper = CassandraAsyncResultSetMapper.<List<Integer>>fromResultSetMapper(rs -> {
                Assertions.assertThat(rs.isFullyFetched()).isTrue();
                Assertions.assertThat(rs.getAvailableWithoutFetching()).isEqualTo(5);
                Assertions.assertThat(rs.getExecutionInfos()).hasSize(3);
                Assertions.assertThat(rs.wasApplied()).isTrue();
                var valueIndex = rs.getColumnDefinitions().firstIndexOf("value");
                var values = new ArrayList<Integer>();
                values.add(rs.one().getInt(valueIndex));
                for (var row : rs) {
                    values.add(row.getInt(valueIndex));
                }
                return values;
            });
            var statement = SimpleStatement.newInstance("SELECT id, value FROM test_table_pages WHERE id = 1").setPageSize(2);

            var result = db.currentSession().executeAsync(statement).thenCompose(mapper::apply).toCompletableFuture().join();

            Assertions.assertThat(result).containsExactly(0, 1, 2, 3, 4);
        });
    }

    @Test
    void testAsyncResultSetMapperSeesColumnsOfEachPage(CassandraParams params) {
        params.execute("create table test_table_altered(id int, num int, value int, primary key (id, num));\n");
        for (int i = 0; i < 4; i++) {
            params.execute("insert into test_table_altered(id, num, value) values (1, " + i + ", " + i + ");\n");
        }

        CassandraTestUtils.withDb(params, db -> {
            var mapper = CassandraAsyncResultSetMapper.<List<Integer>>fromResultSetMapper(rs -> {
                var values = new ArrayList<Integer>();
                var rows = rs.iterator();
                while (rows.hasNext()) {
                    var valueIndex = rs.getColumnDefinitions().firstIndexOf("value");
                    values.add(rows.next().getInt(valueIndex));
                }
                return values;
            });
            var statement = SimpleStatement.newInstance("SELECT * FROM test_table_altered WHERE id = 1").setPageSize(2);
            var firstPage = db.currentSession().executeAsync(statement).toCompletableFuture().join();
            params.execute("alter table test_table_altered add added int;\n");

            var result = mapper.apply(firstPage).toCompletableFuture().join();

            Assertions.assertThat(result).containsExactly(0, 1, 2, 3);
        });
    }
}
