package io.koraframework.telemetry.common;

import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import org.jspecify.annotations.Nullable;

public final class TelemetrySignals<M, L> {

    @Nullable
    private final Tracer tracer;
    private final Tracer noopTracer;
    @Nullable
    private final MeterRegistry meterRegistry;
    private final MeterRegistry noopMeterRegistry;
    private final M metricsFactory;
    private final M noopMetricsFactory;
    private final L loggerFactory;
    private final L noopLoggerFactory;

    public TelemetrySignals(@Nullable Tracer tracer, Tracer noopTracer,
                            @Nullable MeterRegistry meterRegistry, MeterRegistry noopMeterRegistry,
                            M metricsFactory, M noopMetricsFactory,
                            L loggerFactory, L noopLoggerFactory) {
        this.tracer = tracer;
        this.noopTracer = noopTracer;
        this.meterRegistry = meterRegistry;
        this.noopMeterRegistry = noopMeterRegistry;
        this.metricsFactory = metricsFactory;
        this.noopMetricsFactory = noopMetricsFactory;
        this.loggerFactory = loggerFactory;
        this.noopLoggerFactory = noopLoggerFactory;
    }

    public boolean isAnyEnabled(TelemetryConfig config) {
        return this.isTracingEnabled(config) || this.isMetricsEnabled(config) || config.logging().enabled();
    }

    public Tracer tracer(TelemetryConfig config) {
        return this.isTracingEnabled(config) ? this.tracer : this.noopTracer;
    }

    public MeterRegistry meterRegistry(TelemetryConfig config) {
        return this.isMetricsEnabled(config) ? this.meterRegistry : this.noopMeterRegistry;
    }

    public M metricsFactory(TelemetryConfig config) {
        return this.isMetricsEnabled(config) ? this.metricsFactory : this.noopMetricsFactory;
    }

    public L loggerFactory(TelemetryConfig config) {
        return config.logging().enabled() ? this.loggerFactory : this.noopLoggerFactory;
    }

    private boolean isTracingEnabled(TelemetryConfig config) {
        return this.tracer != null && config.tracing().enabled();
    }

    private boolean isMetricsEnabled(TelemetryConfig config) {
        return this.meterRegistry != null && config.metrics().enabled();
    }
}
