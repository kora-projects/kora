package io.koraframework.cache.redis.lettuce;

import io.lettuce.core.GetExArgs;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.async.RedisStringAsyncCommands;
import io.lettuce.core.support.BoundedAsyncPool;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;

final class LettuceCacheUtils {

    private LettuceCacheUtils() { }

    static <C extends StatefulConnection<byte[], byte[]>> Map<byte[], byte[]> getex(BoundedAsyncPool<C> pool,
                                                                                   Function<C, RedisStringAsyncCommands<byte[], byte[]>> commands,
                                                                                   Iterable<byte[]> keys,
                                                                                   long expireAfterMillis) {
        return pool.acquire().thenCompose(connection -> {
            connection.setAutoFlushCommands(false);

            List<CompletableFuture<Map.Entry<byte[], byte[]>>> futures = new ArrayList<>();

            var async = commands.apply(connection);
            for (byte[] key : keys) {
                var future = async.getex(key, GetExArgs.Builder.px(expireAfterMillis))
                    .thenApply(v -> (v == null) ? null : Map.entry(key, v))
                    .toCompletableFuture();

                futures.add(future);
            }

            connection.flushCommands();
            connection.setAutoFlushCommands(true);

            return pool.release(connection)
                .thenCompose(_v -> CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)))
                .thenApply(_void -> futures.stream()
                    .map(f -> f.getNow(null))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toMap(Map.Entry::getKey,
                        Map.Entry::getValue,
                        (k1, k2) -> k2,
                        LinkedHashMap::new)));
        }).join();
    }
}
