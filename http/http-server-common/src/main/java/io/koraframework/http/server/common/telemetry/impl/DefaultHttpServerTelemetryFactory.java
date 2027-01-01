package io.koraframework.http.server.common.telemetry.impl;

import io.koraframework.http.server.common.telemetry.HttpServerTelemetry;
import io.koraframework.http.server.common.telemetry.HttpServerTelemetryConfig;
import io.koraframework.http.server.common.telemetry.HttpServerTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultHttpServerTelemetryFactory implements HttpServerTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("http-server");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultHttpServerMetricsFactory, DefaultHttpServerLoggerFactory> signals;
    @Nullable
    private final DefaultHttpServerBodyConverter bodyLogger;

    public DefaultHttpServerTelemetryFactory(@Nullable MeterRegistry meterRegistry,
                                             @Nullable Tracer tracer,
                                             @Nullable DefaultHttpServerLoggerFactory loggerFactory,
                                             @Nullable DefaultHttpServerMetricsFactory metricsFactory,
                                             @Nullable DefaultHttpServerBodyConverter bodyLogger) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultHttpServerMetricsFactory.INSTANCE), NoopHttpServerMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultHttpServerLoggerFactory.INSTANCE), NoopHttpServerLoggerFactory.INSTANCE
        );
        this.bodyLogger = bodyLogger;
    }

    @Override
    public HttpServerTelemetry get(String name, int port, HttpServerTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopHttpServerTelemetry.INSTANCE;
        }
        return build(
            name, port, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config),
            bodyLogger != null ? bodyLogger : new DefaultHttpServerBodyConverter()
        );
    }

    protected HttpServerTelemetry build(String name,
                                        int port,
                                        HttpServerTelemetryConfig config,
                                        Tracer tracer,
                                        MeterRegistry meterRegistry,
                                        DefaultHttpServerMetricsFactory metricsFactory,
                                        DefaultHttpServerLoggerFactory loggerFactory,
                                        DefaultHttpServerBodyConverter loggerBodyConverter) {
        return new DefaultHttpServerTelemetry(name, port, config, tracer, meterRegistry, metricsFactory, loggerFactory, loggerBodyConverter);
    }
}
