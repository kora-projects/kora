package io.koraframework.cache.caffeine.telemetry.impl;

import io.koraframework.cache.caffeine.telemetry.CaffeineCacheTelemetry;
import io.koraframework.cache.caffeine.telemetry.CaffeineCacheTelemetryConfig;
import io.koraframework.cache.caffeine.telemetry.CaffeineCacheTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultCaffeineCacheTelemetryFactory implements CaffeineCacheTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("caffeine");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultCaffeineCacheMetricsFactory, DefaultCaffeineCacheLoggerFactory> signals;

    public DefaultCaffeineCacheTelemetryFactory(@Nullable Tracer tracer,
                                                @Nullable MeterRegistry meterRegistry,
                                                @Nullable DefaultCaffeineCacheLoggerFactory loggerFactory,
                                                @Nullable DefaultCaffeineCacheMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultCaffeineCacheMetricsFactory.INSTANCE), NoopCaffeineCacheMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultCaffeineCacheLoggerFactory.INSTANCE), NoopCaffeineCacheLoggerFactory.INSTANCE
        );
    }

    @Override
    public CaffeineCacheTelemetry get(String cacheConfigPath, Class<?> cacheImpl, CaffeineCacheTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopCaffeineCacheTelemetry.INSTANCE;
        }
        return build(
            cacheConfigPath, cacheImpl, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected CaffeineCacheTelemetry build(String cacheConfigPath,
                                           Class<?> cacheImpl,
                                           CaffeineCacheTelemetryConfig config,
                                           Tracer tracer,
                                           MeterRegistry meterRegistry,
                                           DefaultCaffeineCacheMetricsFactory metricsFactory,
                                           DefaultCaffeineCacheLoggerFactory loggerFactory) {
        return new DefaultCaffeineCacheTelemetry(cacheConfigPath, cacheImpl, config, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
