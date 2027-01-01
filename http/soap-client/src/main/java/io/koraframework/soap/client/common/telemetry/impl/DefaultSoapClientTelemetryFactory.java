package io.koraframework.soap.client.common.telemetry.impl;

import io.koraframework.soap.client.common.telemetry.SoapClientTelemetry;
import io.koraframework.soap.client.common.telemetry.SoapClientTelemetryConfig;
import io.koraframework.soap.client.common.telemetry.SoapClientTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import io.koraframework.soap.client.common.SoapMethodDescriptor;

public class DefaultSoapClientTelemetryFactory implements SoapClientTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("soap-client");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultSoapClientMetricsFactory, DefaultSoapClientLoggerFactory> signals;

    public DefaultSoapClientTelemetryFactory(@Nullable Tracer tracer,
                                             @Nullable MeterRegistry meterRegistry,
                                             @Nullable DefaultSoapClientLoggerFactory loggerFactory,
                                             @Nullable DefaultSoapClientMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultSoapClientMetricsFactory.INSTANCE), NoopSoapClientMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultSoapClientLoggerFactory.INSTANCE), NoopSoapClientLoggerFactory.INSTANCE
        );
    }

    @Override
    public SoapClientTelemetry get(String clientConfigPath,
                                   String clientCanonicalName,
                                   SoapClientTelemetryConfig config,
                                   SoapMethodDescriptor descriptor,
                                   String url) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopSoapClientTelemetry.INSTANCE;
        }
        return build(
            clientConfigPath, clientCanonicalName, config, descriptor, url,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected SoapClientTelemetry build(String clientConfigPath,
                                        String clientCanonicalName,
                                        SoapClientTelemetryConfig config,
                                        SoapMethodDescriptor descriptor,
                                        String url,
                                        Tracer tracer,
                                        MeterRegistry meterRegistry,
                                        DefaultSoapClientMetricsFactory metricsFactory,
                                        DefaultSoapClientLoggerFactory loggerFactory) {
        return new DefaultSoapClientTelemetry(clientConfigPath, clientCanonicalName, config, descriptor, url, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
