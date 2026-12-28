package io.koraframework.database.common.annotation.processor.cassandra;

import com.datastax.oss.driver.api.core.cql.Row;
import com.datastax.oss.driver.api.core.cql.Statement;
import io.koraframework.common.annotation.Tag;
import io.koraframework.database.cassandra.mapper.result.CassandraAsyncResultSetMapper;
import io.koraframework.database.cassandra.mapper.result.CassandraResultSetMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class CassandraResultsTest extends AbstractCassandraRepositoryTest {
    @Test
    public void testReturnVoid() {
        var repository = compileCassandra(List.of(), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("INSERT INTO test(value) VALUES ('value')")
                void test();
            }
            """);

        repository.invoke("test");
        verify(executor.mockSession).prepare("INSERT INTO test(value) VALUES ('value')");
        verify(executor.mockSession).execute(any(Statement.class));
    }

    @Test
    public void testReturnPrimitive() {
        var mapper = Mockito.mock(CassandraResultSetMapper.class);
        var repository = compileCassandra(List.of(mapper), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                int test();
            }
            """);

        when(mapper.apply(any())).thenReturn(42);
        var result = repository.invoke("test");

        assertThat(result).isEqualTo(42);
        verify(executor.mockSession).prepare("SELECT count(*) FROM test");
        verify(executor.mockSession).execute(any(Statement.class));
        verify(mapper).apply(executor.resultSet);
    }

    @Test
    public void testReturnObject() {
        var mapper = Mockito.mock(CassandraResultSetMapper.class);
        var repository = compileCassandra(List.of(mapper), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                Integer test();
            }
            """);

        when(mapper.apply(any())).thenReturn(42);
        var result = repository.invoke("test");

        assertThat(result).isEqualTo(42);
        verify(executor.mockSession).prepare("SELECT count(*) FROM test");
        verify(executor.mockSession).execute(any(Statement.class));
        verify(mapper).apply(executor.resultSet);
    }

    @Test
    public void testReturnFutureObject() {
        var mapper = Mockito.mock(CassandraAsyncResultSetMapper.class);
        var repository = compileCassandra(List.of(mapper), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                CompletionStage<Integer> test();
            }
            """);

        when(mapper.apply(any())).thenReturn(CompletableFuture.completedFuture(42));
        var result = repository.invoke("test");

        assertThat(result).isEqualTo(42);
        verify(executor.mockSession).prepareAsync("SELECT count(*) FROM test");
        verify(executor.mockSession).executeAsync(any(Statement.class));
        verify(mapper).apply(executor.asyncResultSet);
    }

    @Test
    public void testReturnCompletableFutureObject() {
        var mapper = Mockito.mock(CassandraAsyncResultSetMapper.class);
        var repository = compileCassandra(List.of(mapper), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                CompletableFuture<Integer> test();
            }
            """);

        when(mapper.apply(any())).thenReturn(CompletableFuture.completedFuture(42));
        var result = repository.invoke("test");

        assertThat(result).isEqualTo(42);
        verify(executor.mockSession).prepareAsync("SELECT count(*) FROM test");
        verify(executor.mockSession).executeAsync(any(Statement.class));
        verify(mapper).apply(executor.asyncResultSet);
    }

    @Test
    public void testReturnCompletableFutureVoid() {
        var repository = compileCassandra(List.of(), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                CompletableFuture<Void> test();
            }
            """);

        repository.invoke("test");

        verify(executor.mockSession).prepareAsync("SELECT count(*) FROM test");
        verify(executor.mockSession).executeAsync(any(Statement.class));
    }

    @Test
    public void testReturnFutureVoid() {
        var repository = compileCassandra(List.of(), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                CompletionStage<Void> test();
            }
            """);

        var result = repository.invoke("test");

        verify(executor.mockSession).prepareAsync("SELECT count(*) FROM test");
        verify(executor.mockSession).executeAsync(any(Statement.class));
    }

    @Test
    public void testMultipleMethodsWithSameReturnType() {
        var mapper = Mockito.mock(CassandraResultSetMapper.class);
        var repository = compileCassandra(List.of(mapper), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                Integer test1();
                @Query("SELECT count(*) FROM test")
                Integer test2();
                @Query("SELECT count(*) FROM test")
                Integer test3();
            }
            """);
    }

    @Test
    public void testMultipleMethodsWithSameMapper() {
        var repository = compileCassandra(List.of(newGeneratedObject("TestRowMapper")), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper.class)
                Integer test1();
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper.class)
                Integer test2();
                @Query("SELECT count(*) FROM test")
                @Mapping(TestRowMapper.class)
                Integer test3();
            }
            """, """
            public class TestRowMapper implements CassandraRowMapper<Integer> {
                public Integer apply(Row row) {
                  return 42;
                }
            }
            """);
    }

    @Test
    public void testMethodsWithSameReturnTypeAndDifferentRowMappers() {
        var repository = compileCassandra(List.of(), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT 1")
                @Mapping(RowMapper1.class)
                java.util.List<Integer> test1();

                @Query("SELECT 2")
                @Mapping(RowMapper2.class)
                java.util.List<Integer> test2();

                @Query("SELECT 3")
                @Mapping(RowMapper1.class)
                java.util.List<Integer> test3();
            }
            """, """
            public final class RowMapper1 implements CassandraRowMapper<Integer> {
                public Integer apply(Row row) { return 1; }
            }
            """, """
            public final class RowMapper2 implements CassandraRowMapper<Integer> {
                public Integer apply(Row row) { return 2; }
            }
            """);
        when(executor.resultSet.iterator()).thenAnswer(_ -> List.of(Mockito.mock(Row.class)).iterator());

        assertThat(repository.<List<Integer>>invoke("test1")).containsExactly(1);
        assertThat(repository.<List<Integer>>invoke("test2")).containsExactly(2);
        assertThat(repository.<List<Integer>>invoke("test3")).containsExactly(1);
        assertThat(repository.objectClass.getDeclaredFields()).filteredOn(f -> f.getType() == CassandraResultSetMapper.class).hasSize(2);
    }

    @Test
    public void testMethodsWithSameReturnTypeWithAndWithoutRowMapper() {
        var intMapper = Mockito.mock(CassandraResultSetMapper.class);
        var longMapper = Mockito.mock(CassandraResultSetMapper.class);
        when(intMapper.apply(any())).thenReturn(List.of(0));
        when(longMapper.apply(any())).thenReturn(List.of(0L));
        var repository = compileCassandra(List.of(intMapper, longMapper), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT 1")
                java.util.List<Integer> test1();

                @Query("SELECT 2")
                @Mapping(RowMapper1.class)
                java.util.List<Integer> test2();

                @Query("SELECT 3")
                @Mapping(RowMapper2.class)
                java.util.List<Long> test3();

                @Query("SELECT 4")
                java.util.List<Long> test4();
            }
            """, """
            public final class RowMapper1 implements CassandraRowMapper<Integer> {
                public Integer apply(Row row) { return 1; }
            }
            """, """
            public final class RowMapper2 implements CassandraRowMapper<Long> {
                public Long apply(Row row) { return 2L; }
            }
            """);
        when(executor.resultSet.iterator()).thenAnswer(_ -> List.of(Mockito.mock(Row.class)).iterator());

        assertThat(repository.<List<Integer>>invoke("test1")).containsExactly(0);
        assertThat(repository.<List<Integer>>invoke("test2")).containsExactly(1);
        assertThat(repository.<List<Long>>invoke("test3")).containsExactly(2L);
        assertThat(repository.<List<Long>>invoke("test4")).containsExactly(0L);
    }

    @Test
    public void testMethodsWithSameName() {
        var mapper1 = Mockito.mock(CassandraResultSetMapper.class);
        var mapper2 = Mockito.mock(CassandraResultSetMapper.class);
        var repository = compileCassandra(List.of(mapper1, mapper2), """
            @Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test WHERE test = :test")
                Integer test(int test);
                @Query("SELECT count(*) FROM test WHERE test = :test")
                Integer test(long test);
                @Query("SELECT count(*) FROM test WHERE test = :test")
                Long test(String test);
            }
            """);
    }

    @Test
    public void testTagOnResultMapper() throws ClassNotFoundException {
        var mapper = Mockito.mock(CassandraResultSetMapper.class);
        var repository = compileCassandra(List.of(mapper), """
            import io.koraframework.common.annotation.Tag;@Repository
            public interface TestRepository extends CassandraRepository {
                @Query("SELECT count(*) FROM test")
                @Tag(TestRepository.class)
                Integer test();
            }
            """);

        when(mapper.apply(any())).thenReturn(42);
        var result = repository.invoke("test");

        assertThat(result).isEqualTo(42);
        verify(executor.mockSession).prepare("SELECT count(*) FROM test");
        verify(executor.mockSession).execute(any(Statement.class));
        verify(mapper).apply(executor.resultSet);

        var mapperConstructorParameter = repository.objectClass.getConstructors()[0].getParameters()[1];
        assertThat(mapperConstructorParameter.getType()).isEqualTo(CassandraResultSetMapper.class);
        var tag = mapperConstructorParameter.getAnnotation(Tag.class);
        assertThat(tag).isNotNull();
        assertThat(tag.value()).isEqualTo(compileResult.loadClass("TestRepository"));
    }
}
