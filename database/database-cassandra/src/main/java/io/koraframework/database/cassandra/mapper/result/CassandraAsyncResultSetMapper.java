package io.koraframework.database.cassandra.mapper.result;

import com.datastax.oss.driver.api.core.cql.AsyncResultSet;
import io.koraframework.common.annotation.Mapping;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public interface CassandraAsyncResultSetMapper<T> extends Mapping.MappingFunction {

    CompletionStage<T> apply(AsyncResultSet rows);

    static <T> CassandraAsyncResultSetMapper<T> one(CassandraRowMapper<T> rowMapper) {
        return rows -> {
            var first = rows.one();
            if (first != null) {
                return CompletableFuture.completedFuture(rowMapper.apply(first));
            } else {
                return CompletableFuture.completedFuture(null);
            }
        };
    }

    static <T> CassandraAsyncResultSetMapper<List<T>> list(CassandraRowMapper<T> rowMapper) {
        return rs -> {
            var result = new ArrayList<T>(rs.remaining());
            return extractAndMapRows(rs, result, rowMapper);
        };
    }

    /**
     * <b>Русский</b>: Загружает все страницы результата и передаёт их синхронному конвертеру как один результат.
     * Подходит для конвертеров, которым нужны сразу все строки, например для сборки {@code @Embedded} коллекции.
     * <hr>
     * <b>English</b>: Fetches all pages of the result and passes them to the synchronous mapper as one result.
     * Suits mappers that need all rows at once, for example to gather an {@code @Embedded} collection.
     */
    static <T> CassandraAsyncResultSetMapper<T> fromResultSetMapper(CassandraResultSetMapper<T> resultSetMapper) {
        return rs -> FetchedResultSet.fetchAll(rs).thenApply(resultSetMapper::apply);
    }

    private static <T> CompletionStage<List<T>> extractAndMapRows(AsyncResultSet resultSet, List<T> previousResults, CassandraRowMapper<T> rowMapper) {
        for (var row : resultSet.currentPage()) {
            previousResults.add(rowMapper.apply(row));
        }
        if (resultSet.hasMorePages()) {
            return resultSet.fetchNextPage().thenCompose(nextRs -> extractAndMapRows(nextRs, previousResults, rowMapper));
        } else {
            return CompletableFuture.completedFuture(previousResults);
        }
    }
}
