package io.koraframework.resilient.circuitbreaker.telemetry.impl;

import io.koraframework.resilient.circuitbreaker.telemetry.*;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultCircuitBreakerTelemetryFactory implements CircuitBreakerTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("resilient-circuitbreaker");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultCircuitBreakerMetricsFactory, DefaultCircuitBreakerLoggerFactory> signals;

    public DefaultCircuitBreakerTelemetryFactory(@Nullable Tracer tracer,
                                                 @Nullable MeterRegistry meterRegistry,
                                                 @Nullable DefaultCircuitBreakerLoggerFactory loggerFactory,
                                                 @Nullable DefaultCircuitBreakerMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultCircuitBreakerMetricsFactory.INSTANCE), NoopCircuitBreakerMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultCircuitBreakerLoggerFactory.INSTANCE), NoopCircuitBreakerLoggerFactory.INSTANCE
        );
    }

    @Override
    public CircuitBreakerTelemetry get(String name, CircuitBreakerTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopCircuitBreakerTelemetry.INSTANCE;
        }
        return build(
            name, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected CircuitBreakerTelemetry build(String name,
                                            CircuitBreakerTelemetryConfig config,
                                            Tracer tracer,
                                            MeterRegistry meterRegistry,
                                            DefaultCircuitBreakerMetricsFactory metricsFactory,
                                            DefaultCircuitBreakerLoggerFactory loggerFactory) {
        return new DefaultCircuitBreakerTelemetry(name, config, NOOP_TRACER, meterRegistry, metricsFactory, loggerFactory);
    }
}
