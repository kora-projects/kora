package io.koraframework.camunda.zeebe.worker.telemetry.impl;

import io.koraframework.camunda.zeebe.worker.telemetry.ZeebeWorkerTelemetry;
import io.koraframework.camunda.zeebe.worker.telemetry.ZeebeWorkerTelemetryConfig;
import io.koraframework.camunda.zeebe.worker.telemetry.ZeebeWorkerTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultZeebeWorkerTelemetryFactory implements ZeebeWorkerTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("zeebe-worker");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultZeebeWorkerMetricsFactory, DefaultZeebeWorkerLoggerFactory> signals;

    public DefaultZeebeWorkerTelemetryFactory(@Nullable MeterRegistry meterRegistry,
                                              @Nullable Tracer tracer,
                                              @Nullable DefaultZeebeWorkerLoggerFactory loggerFactory,
                                              @Nullable DefaultZeebeWorkerMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultZeebeWorkerMetricsFactory.INSTANCE), NoopZeebeWorkerMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultZeebeWorkerLoggerFactory.INSTANCE), NoopZeebeWorkerLoggerFactory.INSTANCE
        );
    }

    @Override
    public ZeebeWorkerTelemetry get(ZeebeWorkerTelemetryConfig config, String workerType) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopZeebeWorkerTelemetry.INSTANCE;
        }
        return build(
            config, workerType,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected ZeebeWorkerTelemetry build(ZeebeWorkerTelemetryConfig config,
                                         String workerType,
                                         Tracer tracer,
                                         MeterRegistry meterRegistry,
                                         DefaultZeebeWorkerMetricsFactory metricsFactory,
                                         DefaultZeebeWorkerLoggerFactory loggerFactory) {
        return new DefaultZeebeWorkerTelemetry(config, workerType, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
