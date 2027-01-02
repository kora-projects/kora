package io.koraframework.database.cassandra.mapper.result;

import com.datastax.oss.driver.api.core.cql.AsyncResultSet;
import com.datastax.oss.driver.api.core.cql.ColumnDefinitions;
import com.datastax.oss.driver.api.core.cql.ExecutionInfo;
import com.datastax.oss.driver.api.core.cql.ResultSet;
import com.datastax.oss.driver.api.core.cql.Row;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

final class FetchedResultSet implements ResultSet {
    private final boolean applied;
    private final List<ExecutionInfo> executionInfos = new ArrayList<>();
    private final Queue<Row> rows = new ArrayDeque<>();
    private ColumnDefinitions columnDefinitions;

    private FetchedResultSet(AsyncResultSet firstPage) {
        this.columnDefinitions = firstPage.getColumnDefinitions();
        this.applied = firstPage.wasApplied();
    }

    static CompletionStage<ResultSet> fetchAll(AsyncResultSet firstPage) {
        return new FetchedResultSet(firstPage).fetchFrom(firstPage);
    }

    private CompletionStage<ResultSet> fetchFrom(AsyncResultSet page) {
        this.executionInfos.add(page.getExecutionInfo());
        for (var row : page.currentPage()) {
            this.rows.add(row);
        }
        if (page.hasMorePages()) {
            return page.fetchNextPage().thenCompose(this::fetchFrom);
        }
        return CompletableFuture.completedFuture(this);
    }

    @Override
    public Iterator<Row> iterator() {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                var row = rows.peek();
                if (row == null) {
                    return false;
                }
                columnDefinitions = row.getColumnDefinitions();
                return true;
            }

            @Override
            public Row next() {
                var row = rows.remove();
                columnDefinitions = row.getColumnDefinitions();
                return row;
            }
        };
    }

    @Override
    public ColumnDefinitions getColumnDefinitions() {
        return this.columnDefinitions;
    }

    @Override
    public List<ExecutionInfo> getExecutionInfos() {
        return this.executionInfos;
    }

    @Override
    public boolean isFullyFetched() {
        return true;
    }

    @Override
    public int getAvailableWithoutFetching() {
        return this.rows.size();
    }

    @Override
    public boolean wasApplied() {
        return this.applied;
    }
}
