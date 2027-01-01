package io.koraframework.cache.redis.telemetry.impl;

import io.koraframework.cache.redis.telemetry.RedisCacheTelemetry;
import io.koraframework.cache.redis.telemetry.RedisCacheTelemetryConfig;
import io.koraframework.cache.redis.telemetry.RedisCacheTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultRedisCacheTelemetryFactory implements RedisCacheTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("redis-lettuce");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultRedisCacheMetricsFactory, DefaultRedisCacheLoggerFactory> signals;

    public DefaultRedisCacheTelemetryFactory(@Nullable Tracer tracer,
                                             @Nullable MeterRegistry meterRegistry,
                                             @Nullable DefaultRedisCacheLoggerFactory loggerFactory,
                                             @Nullable DefaultRedisCacheMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultRedisCacheMetricsFactory.INSTANCE), NoopRedisCacheMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultRedisCacheLoggerFactory.INSTANCE), NoopRedisCacheLoggerFactory.INSTANCE
        );
    }

    @Override
    public RedisCacheTelemetry get(String cacheConfigPath, Class<?> cacheImpl, RedisCacheTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopRedisCacheTelemetry.INSTANCE;
        }
        return build(
            cacheConfigPath, cacheImpl, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected RedisCacheTelemetry build(String cacheConfigPath,
                                        Class<?> cacheImpl,
                                        RedisCacheTelemetryConfig config,
                                        Tracer tracer,
                                        MeterRegistry meterRegistry,
                                        DefaultRedisCacheMetricsFactory metricsFactory,
                                        DefaultRedisCacheLoggerFactory loggerFactory) {
        return new DefaultRedisCacheTelemetry(cacheConfigPath, cacheImpl, config, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
