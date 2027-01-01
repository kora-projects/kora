package io.koraframework.kafka.common.producer.telemetry.impl;

import io.koraframework.kafka.common.producer.telemetry.KafkaPublisherTelemetry;
import io.koraframework.kafka.common.producer.telemetry.KafkaPublisherTelemetryConfig;
import io.koraframework.kafka.common.producer.telemetry.KafkaPublisherTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.Properties;

public class DefaultKafkaPublisherTelemetryFactory implements KafkaPublisherTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("kafka-publisher");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultKafkaPublisherMetricsFactory, DefaultKafkaPublisherLoggerFactory> signals;

    public DefaultKafkaPublisherTelemetryFactory(@Nullable Tracer tracer,
                                                 @Nullable MeterRegistry meterRegistry,
                                                 @Nullable DefaultKafkaPublisherLoggerFactory loggerFactory,
                                                 @Nullable DefaultKafkaPublisherMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultKafkaPublisherMetricsFactory.INSTANCE), NoopKafkaPublisherMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultKafkaPublisherLoggerFactory.INSTANCE), NoopKafkaPublisherLoggerFactory.INSTANCE
        );
    }

    @Override
    public KafkaPublisherTelemetry get(String publisherConfig, String publisherCanonicalName, KafkaPublisherTelemetryConfig config, Properties properties) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopKafkaPublisherTelemetry.INSTANCE;
        }
        return build(
            publisherConfig, publisherCanonicalName, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config),
            properties
        );
    }

    protected KafkaPublisherTelemetry build(String publisherConfig,
                                            String publisherCanonicalName,
                                            KafkaPublisherTelemetryConfig config,
                                            Tracer tracer,
                                            MeterRegistry meterRegistry,
                                            DefaultKafkaPublisherMetricsFactory metricsFactory,
                                            DefaultKafkaPublisherLoggerFactory loggerFactory,
                                            Properties properties) {
        return new DefaultKafkaPublisherTelemetry(publisherConfig, publisherCanonicalName, config, tracer, meterRegistry, metricsFactory, loggerFactory, properties);
    }
}
