package io.koraframework.resilient.retry.telemetry.impl;

import io.koraframework.resilient.retry.telemetry.*;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultRetryTelemetryFactory implements RetryTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("resilient-retry");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultRetryMetricsFactory, DefaultRetryLoggerFactory> signals;

    public DefaultRetryTelemetryFactory(@Nullable Tracer tracer,
                                        @Nullable MeterRegistry meterRegistry,
                                        @Nullable DefaultRetryLoggerFactory loggerFactory,
                                        @Nullable DefaultRetryMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultRetryMetricsFactory.INSTANCE), NoopRetryMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultRetryLoggerFactory.INSTANCE), NoopRetryLoggerFactory.INSTANCE
        );
    }

    @Override
    public RetryTelemetry get(String name, RetryTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopRetryTelemetry.INSTANCE;
        }
        return build(
            name, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected RetryTelemetry build(String name,
                                   RetryTelemetryConfig config,
                                   Tracer tracer,
                                   MeterRegistry meterRegistry,
                                   DefaultRetryMetricsFactory metricsFactory,
                                   DefaultRetryLoggerFactory loggerFactory) {
        return new DefaultRetryTelemetry(name, config, NOOP_TRACER, meterRegistry, metricsFactory, loggerFactory);
    }
}
