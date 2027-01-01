package io.koraframework.camunda.rest.telemetry.impl;

import io.koraframework.camunda.rest.telemetry.CamundaRestTelemetry;
import io.koraframework.camunda.rest.telemetry.CamundaRestTelemetryConfig;
import io.koraframework.camunda.rest.telemetry.CamundaRestTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultCamundaRestTelemetryFactory implements CamundaRestTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("camunda-rest");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultCamundaRestMetricsFactory, DefaultCamundaRestLoggerFactory> signals;

    public DefaultCamundaRestTelemetryFactory(@Nullable Tracer tracer,
                                              @Nullable MeterRegistry meterRegistry,
                                              @Nullable DefaultCamundaRestLoggerFactory loggerFactory,
                                              @Nullable DefaultCamundaRestMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultCamundaRestMetricsFactory.INSTANCE), NoopCamundaRestMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultCamundaRestLoggerFactory.INSTANCE), NoopCamundaRestLoggerFactory.INSTANCE
        );
    }

    @Override
    public CamundaRestTelemetry get(CamundaRestTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopCamundaRestTelemetry.INSTANCE;
        }
        return build(
            config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected CamundaRestTelemetry build(CamundaRestTelemetryConfig config,
                                         Tracer tracer,
                                         MeterRegistry meterRegistry,
                                         DefaultCamundaRestMetricsFactory metricsFactory,
                                         DefaultCamundaRestLoggerFactory loggerFactory) {
        return new DefaultCamundaRestTelemetry(config, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
