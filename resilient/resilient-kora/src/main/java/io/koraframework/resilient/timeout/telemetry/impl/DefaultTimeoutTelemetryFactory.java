package io.koraframework.resilient.timeout.telemetry.impl;

import io.koraframework.resilient.timeout.telemetry.*;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultTimeoutTelemetryFactory implements TimeoutTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("resilient-timeout");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultTimeoutMetricsFactory, DefaultTimeoutLoggerFactory> signals;

    public DefaultTimeoutTelemetryFactory(@Nullable Tracer tracer,
                                          @Nullable MeterRegistry meterRegistry,
                                          @Nullable DefaultTimeoutLoggerFactory loggerFactory,
                                          @Nullable DefaultTimeoutMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultTimeoutMetricsFactory.INSTANCE), NoopTimeoutMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultTimeoutLoggerFactory.INSTANCE), NoopTimeoutLoggerFactory.INSTANCE
        );
    }

    @Override
    public TimeoutTelemetry get(String name, TimeoutTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopTimeoutTelemetry.INSTANCE;
        }
        return build(
            name, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected TimeoutTelemetry build(String name,
                                     TimeoutTelemetryConfig config,
                                     Tracer tracer,
                                     MeterRegistry meterRegistry,
                                     DefaultTimeoutMetricsFactory metricsFactory,
                                     DefaultTimeoutLoggerFactory loggerFactory) {
        return new DefaultTimeoutTelemetry(name, config, NOOP_TRACER, meterRegistry, metricsFactory, loggerFactory);
    }
}
