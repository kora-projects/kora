package io.koraframework.http.client.common.telemetry.impl;

import io.koraframework.http.client.common.telemetry.HttpClientTelemetry;
import io.koraframework.http.client.common.telemetry.HttpClientTelemetryConfig;
import io.koraframework.http.client.common.telemetry.HttpClientTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultHttpClientTelemetryFactory implements HttpClientTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("http-client");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultHttpClientMetricsFactory, DefaultHttpClientLoggerFactory> signals;
    @Nullable
    private final DefaultHttpClientBodyConverter loggerBodyConverter;

    public DefaultHttpClientTelemetryFactory(@Nullable Tracer tracer,
                                             @Nullable MeterRegistry meterRegistry,
                                             @Nullable DefaultHttpClientLoggerFactory loggerFactory,
                                             @Nullable DefaultHttpClientMetricsFactory metricsFactory,
                                             @Nullable DefaultHttpClientBodyConverter loggerBodyConverter) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultHttpClientMetricsFactory.INSTANCE), NoopHttpClientMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultHttpClientLoggerFactory.INSTANCE), NoopHttpClientLoggerFactory.INSTANCE
        );
        this.loggerBodyConverter = loggerBodyConverter;
    }

    @Override
    public HttpClientTelemetry get(String clientConfigPath, String clientCanonicalName, HttpClientTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopHttpClientTelemetry.INSTANCE;
        }
        return build(
            clientConfigPath, clientCanonicalName, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config),
            loggerBodyConverter != null ? loggerBodyConverter : new DefaultHttpClientBodyConverter()
        );
    }

    protected HttpClientTelemetry build(String clientConfigPath,
                                        String clientCanonicalName,
                                        HttpClientTelemetryConfig config,
                                        Tracer tracer,
                                        MeterRegistry meterRegistry,
                                        DefaultHttpClientMetricsFactory metricsFactory,
                                        DefaultHttpClientLoggerFactory loggerFactory,
                                        DefaultHttpClientBodyConverter loggerBodyConverter) {
        return new DefaultHttpClientTelemetry(clientConfigPath, clientCanonicalName, config, tracer, meterRegistry, metricsFactory, loggerFactory, loggerBodyConverter);
    }
}
