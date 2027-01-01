package io.koraframework.resilient.ratelimiter.telemetry.impl;

import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.binder.BaseUnits;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;

public class DefaultRateLimiterMetricsFactory {

    public static final DefaultRateLimiterMetricsFactory INSTANCE = new DefaultRateLimiterMetricsFactory();

    public DefaultRateLimiterMetrics create(DefaultRateLimiterTelemetry.TelemetryContext context) {
        return new DefaultRateLimiterMetrics(context);
    }

    public static class DefaultRateLimiterMetrics {

        public record AcquireKey(String name,
                                 String status,
                                 @Nullable Tags extraTags) {

            public AcquireKey withExtraTags(Tags tags) {
                return new AcquireKey(name, status, tags);
            }
        }

        protected final ConcurrentHashMap<AcquireKey, Counter> acquireCache = new ConcurrentHashMap<>();
        protected final DefaultRateLimiterTelemetry.TelemetryContext context;

        public DefaultRateLimiterMetrics(DefaultRateLimiterTelemetry.TelemetryContext context) {
            this.context = context;
        }

        public void recordAcquire(boolean acquired) {
            var key = createMetricAcquireKey(acquired);
            var meter = this.acquireCache.computeIfAbsent(key, k -> createMetricAcquire(k).register(this.context.meterRegistry()));
            meter.increment();
        }

        protected AcquireKey createMetricAcquireKey(boolean acquired) {
            return new AcquireKey(this.context.name(), acquired ? "acquired" : "rejected", null);
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Counter.Builder createMetricAcquire(AcquireKey metricKey) {
            var tags = Tags.of(
                    "resilient.name", metricKey.name(),
                    "resilient.status", metricKey.status())
                .and(MetricTags.configured(this.context.config().metrics()))
                .and(metricKey.extraTags());

            return Counter.builder("resilient.ratelimiter.acquire")
                .baseUnit(BaseUnits.OPERATIONS)
                .tags(tags);
        }
    }
}
