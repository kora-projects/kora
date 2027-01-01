package io.koraframework.resilient.ratelimiter.telemetry.impl;

import io.koraframework.resilient.ratelimiter.telemetry.*;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultRateLimiterTelemetryFactory implements RateLimiterTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("resilient-ratelimiter");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultRateLimiterMetricsFactory, DefaultRateLimiterLoggerFactory> signals;

    public DefaultRateLimiterTelemetryFactory(@Nullable Tracer tracer,
                                              @Nullable MeterRegistry meterRegistry,
                                              @Nullable DefaultRateLimiterLoggerFactory loggerFactory,
                                              @Nullable DefaultRateLimiterMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultRateLimiterMetricsFactory.INSTANCE), NoopRateLimiterMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultRateLimiterLoggerFactory.INSTANCE), NoopRateLimiterLoggerFactory.INSTANCE
        );
    }

    @Override
    public RateLimiterTelemetry get(String name, RateLimiterTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopRateLimiterTelemetry.INSTANCE;
        }
        return build(
            name, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected RateLimiterTelemetry build(String name,
                                         RateLimiterTelemetryConfig config,
                                         Tracer tracer,
                                         MeterRegistry meterRegistry,
                                         DefaultRateLimiterMetricsFactory metricsFactory,
                                         DefaultRateLimiterLoggerFactory loggerFactory) {
        return new DefaultRateLimiterTelemetry(name, config, NOOP_TRACER, meterRegistry, metricsFactory, loggerFactory);
    }
}
