package io.koraframework.resilient.distributed.ratelimiter.lettuce;

import io.koraframework.resilient.distributed.ratelimiter.DistributedRateLimiterConfig;
import io.koraframework.resilient.distributed.ratelimiter.KoraDistributedRateLimiter;
import io.koraframework.resilient.ratelimiter.RateLimiterConfig;
import io.koraframework.resilient.ratelimiter.telemetry.impl.NoopRateLimiterTelemetry;
import io.koraframework.test.redis.RedisParams;
import io.koraframework.test.redis.RedisTestContainer;
import io.lettuce.core.RedisClient;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

@RedisTestContainer
class LettuceDistributedRateLimiterClientTests {

    @Test
    void tokenBucketBurstAfterLightTrafficIsBoundedByLimitForPeriod(RedisParams redis) throws Exception {
        try (var redisClient = RedisClient.create(redis.uri().toString())) {
            var client = new LettuceDistributedRateLimiterClient(redisClient);
            client.init();
            try {
                var config = config(20, Duration.ofSeconds(1));
                var rateLimiter = new KoraDistributedRateLimiter("rl", config, client, NoopRateLimiterTelemetry.INSTANCE);
                for (int i = 0; i < 20; i++) {
                    assertTrue(rateLimiter.tryAcquire());
                    Thread.sleep(100);
                }

                int granted = 0;
                var started = System.nanoTime();
                for (int i = 0; i < 100; i++) {
                    if (rateLimiter.tryAcquire()) {
                        granted++;
                    }
                }
                var refilled = Duration.ofNanos(System.nanoTime() - started).toMillis() / 50 + 1;

                assertTrue(granted >= 20, "granted " + granted);
                assertTrue(granted <= 20 + refilled, "granted " + granted + ", refilled during the burst " + refilled);
            } finally {
                client.release();
            }
        }
    }

    private static DistributedRateLimiterConfig config(int limitForPeriod, Duration limitRefreshPeriod) {
        var keyPrefix = UUID.randomUUID().toString();
        return new DistributedRateLimiterConfig() {
            @Override
            public int limitForPeriod() {
                return limitForPeriod;
            }

            @Override
            public Duration limitRefreshPeriod() {
                return limitRefreshPeriod;
            }

            @Override
            public String keyPrefix() {
                return keyPrefix;
            }

            @Override
            public RateLimiterConfig.@Nullable TelemetryConfig telemetry() {
                return null;
            }
        };
    }
}
