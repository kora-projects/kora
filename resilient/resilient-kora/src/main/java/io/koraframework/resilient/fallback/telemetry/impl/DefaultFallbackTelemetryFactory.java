package io.koraframework.resilient.fallback.telemetry.impl;

import io.koraframework.resilient.fallback.telemetry.*;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultFallbackTelemetryFactory implements FallbackTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("resilient-fallback");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultFallbackMetricsFactory, DefaultFallbackLoggerFactory> signals;

    public DefaultFallbackTelemetryFactory(@Nullable Tracer tracer,
                                           @Nullable MeterRegistry meterRegistry,
                                           @Nullable DefaultFallbackLoggerFactory loggerFactory,
                                           @Nullable DefaultFallbackMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultFallbackMetricsFactory.INSTANCE), NoopFallbackMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultFallbackLoggerFactory.INSTANCE), NoopFallbackLoggerFactory.INSTANCE
        );
    }

    @Override
    public FallbackTelemetry get(String name, FallbackTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopFallbackTelemetry.INSTANCE;
        }
        return build(
            name, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected FallbackTelemetry build(String name,
                                      FallbackTelemetryConfig config,
                                      Tracer tracer,
                                      MeterRegistry meterRegistry,
                                      DefaultFallbackMetricsFactory metricsFactory,
                                      DefaultFallbackLoggerFactory loggerFactory) {
        return new DefaultFallbackTelemetry(name, config, NOOP_TRACER, meterRegistry, metricsFactory, loggerFactory);
    }
}
