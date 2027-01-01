package io.koraframework.s3.client.kora.telemetry.impl;

import io.koraframework.s3.client.kora.telemetry.S3ClientTelemetry;
import io.koraframework.s3.client.kora.telemetry.S3ClientTelemetryConfig;
import io.koraframework.s3.client.kora.telemetry.S3ClientTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultS3ClientTelemetryFactory implements S3ClientTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("s3-client-kora-telemetry");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultS3ClientMetricsFactory, DefaultS3ClientLoggerFactory> signals;

    public DefaultS3ClientTelemetryFactory(@Nullable Tracer tracer,
                                           @Nullable MeterRegistry meterRegistry,
                                           @Nullable DefaultS3ClientLoggerFactory loggerFactory,
                                           @Nullable DefaultS3ClientMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultS3ClientMetricsFactory.INSTANCE), NoopS3ClientMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultS3ClientLoggerFactory.INSTANCE), NoopS3ClientLoggerFactory.INSTANCE
        );
    }

    @Override
    public S3ClientTelemetry get(String clientConfigPath, Class<?> clientType, S3ClientTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopS3ClientTelemetry.INSTANCE;
        }
        return build(
            clientConfigPath, clientType, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected S3ClientTelemetry build(String clientConfigPath,
                                      Class<?> clientType,
                                      S3ClientTelemetryConfig config,
                                      Tracer tracer,
                                      MeterRegistry meterRegistry,
                                      DefaultS3ClientMetricsFactory metricsFactory,
                                      DefaultS3ClientLoggerFactory loggerFactory) {
        return new DefaultS3ClientTelemetry(clientConfigPath, clientType, config, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
