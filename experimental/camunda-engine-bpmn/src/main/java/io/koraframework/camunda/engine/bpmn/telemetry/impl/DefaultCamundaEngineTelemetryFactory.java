package io.koraframework.camunda.engine.bpmn.telemetry.impl;

import io.koraframework.camunda.engine.bpmn.telemetry.CamundaEngineTelemetry;
import io.koraframework.camunda.engine.bpmn.telemetry.CamundaEngineTelemetryConfig;
import io.koraframework.camunda.engine.bpmn.telemetry.CamundaEngineTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultCamundaEngineTelemetryFactory implements CamundaEngineTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("camunda-engine-bpmn");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultCamundaEngineMetricsFactory, DefaultCamundaEngineLoggerFactory> signals;

    public DefaultCamundaEngineTelemetryFactory(@Nullable Tracer tracer,
                                                @Nullable MeterRegistry meterRegistry,
                                                @Nullable DefaultCamundaEngineLoggerFactory loggerFactory,
                                                @Nullable DefaultCamundaEngineMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultCamundaEngineMetricsFactory.INSTANCE), NoopCamundaEngineMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultCamundaEngineLoggerFactory.INSTANCE), NoopCamundaEngineLoggerFactory.INSTANCE
        );
    }

    @Override
    public CamundaEngineTelemetry get(CamundaEngineTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopCamundaEngineTelemetry.INSTANCE;
        }
        return build(
            config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected CamundaEngineTelemetry build(CamundaEngineTelemetryConfig config,
                                           Tracer tracer,
                                           MeterRegistry meterRegistry,
                                           DefaultCamundaEngineMetricsFactory metricsFactory,
                                           DefaultCamundaEngineLoggerFactory loggerFactory) {
        return new DefaultCamundaEngineTelemetry(config, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
