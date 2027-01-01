package io.koraframework.grpc.server.telemetry.impl;

import io.koraframework.grpc.server.telemetry.GrpcServerTelemetry;
import io.koraframework.grpc.server.telemetry.GrpcServerTelemetryConfig;
import io.koraframework.grpc.server.telemetry.GrpcServerTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultGrpcServerTelemetryFactory implements GrpcServerTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("grpc-server");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultGrpcServerMetricsFactory, DefaultGrpcServerLoggerFactory> signals;
    @Nullable
    private final DefaultGrpcServerBodyConverter bodyConverter;

    public DefaultGrpcServerTelemetryFactory(@Nullable Tracer tracer,
                                             @Nullable MeterRegistry meterRegistry,
                                             @Nullable DefaultGrpcServerLoggerFactory loggerFactory,
                                             @Nullable DefaultGrpcServerMetricsFactory metricsFactory,
                                             @Nullable DefaultGrpcServerBodyConverter bodyConverter) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultGrpcServerMetricsFactory.INSTANCE), NoopGrpcServerMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultGrpcServerLoggerFactory.INSTANCE), NoopGrpcServerLoggerFactory.INSTANCE
        );
        this.bodyConverter = bodyConverter;
    }

    @Override
    public GrpcServerTelemetry get(String name, int port, GrpcServerTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopGrpcServerTelemetry.INSTANCE;
        }
        return build(
            name, port, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected GrpcServerTelemetry build(String name,
                                        int port,
                                        GrpcServerTelemetryConfig config,
                                        Tracer tracer,
                                        MeterRegistry meterRegistry,
                                        DefaultGrpcServerMetricsFactory metricsFactory,
                                        DefaultGrpcServerLoggerFactory loggerFactory) {
        var enabledBodyConverter = this.bodyConverter != null
            ? this.bodyConverter
            : new DefaultGrpcServerBodyConverter();
        return new DefaultGrpcServerTelemetry(name, port, config, tracer, meterRegistry, metricsFactory, loggerFactory, enabledBodyConverter);
    }
}
