package io.koraframework.grpc.client.telemetry.impl;

import io.grpc.ServiceDescriptor;
import io.koraframework.grpc.client.telemetry.GrpcClientTelemetry;
import io.koraframework.grpc.client.telemetry.GrpcClientTelemetryConfig;
import io.koraframework.grpc.client.telemetry.GrpcClientTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Objects;

public class DefaultGrpcClientTelemetryFactory implements GrpcClientTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("grpc-client");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultGrpcClientMetricsFactory, DefaultGrpcClientLoggerFactory> signals;

    public DefaultGrpcClientTelemetryFactory(@Nullable Tracer tracer,
                                             @Nullable MeterRegistry meterRegistry,
                                             @Nullable DefaultGrpcClientLoggerFactory loggerFactory,
                                             @Nullable DefaultGrpcClientMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultGrpcClientMetricsFactory.INSTANCE), NoopGrpcClientMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultGrpcClientLoggerFactory.INSTANCE), NoopGrpcClientLoggerFactory.INSTANCE
        );
    }

    @Override
    public GrpcClientTelemetry get(GrpcClientTelemetryConfig config, ServiceDescriptor service, URI uri) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopGrpcClientTelemetry.INSTANCE;
        }
        return build(
            config, service, uri,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected GrpcClientTelemetry build(GrpcClientTelemetryConfig config,
                                        ServiceDescriptor service,
                                        URI uri,
                                        Tracer tracer,
                                        MeterRegistry meterRegistry,
                                        DefaultGrpcClientMetricsFactory metricsFactory,
                                        DefaultGrpcClientLoggerFactory loggerFactory) {
        return new DefaultGrpcClientTelemetry(config, service, uri, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
