package io.koraframework.s3.client.aws.telemetry.impl;

import io.koraframework.s3.client.aws.telemetry.AwsS3ClientTelemetry;
import io.koraframework.s3.client.aws.telemetry.AwsS3ClientTelemetryConfig;
import io.koraframework.s3.client.aws.telemetry.AwsS3ClientTelemetryFactory;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultAwsS3ClientTelemetryFactory implements AwsS3ClientTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("s3-client-aws-telemetry");
    public static final MeterRegistry NOOP_METER_REGISTRY = new CompositeMeterRegistry();

    private final TelemetrySignals<DefaultAwsS3ClientMetricsFactory, DefaultAwsS3ClientLoggerFactory> signals;

    public DefaultAwsS3ClientTelemetryFactory(@Nullable Tracer tracer,
                                              @Nullable MeterRegistry meterRegistry,
                                              @Nullable DefaultAwsS3ClientLoggerFactory loggerFactory,
                                              @Nullable DefaultAwsS3ClientMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultAwsS3ClientMetricsFactory.INSTANCE), NoopAwsS3ClientMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultAwsS3ClientLoggerFactory.INSTANCE), NoopAwsS3ClientLoggerFactory.INSTANCE
        );
    }

    @Override
    public AwsS3ClientTelemetry get(String clientConfigPath, Class<?> clientType, AwsS3ClientTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopAwsS3ClientTelemetry.INSTANCE;
        }
        return build(
            clientConfigPath, clientType, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected AwsS3ClientTelemetry build(String clientConfigPath,
                                         Class<?> clientType,
                                         AwsS3ClientTelemetryConfig config,
                                         Tracer tracer,
                                         MeterRegistry meterRegistry,
                                         DefaultAwsS3ClientMetricsFactory metricsFactory,
                                         DefaultAwsS3ClientLoggerFactory loggerFactory) {
        return new DefaultAwsS3ClientTelemetry(clientConfigPath, clientType, config, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
