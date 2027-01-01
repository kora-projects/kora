package io.koraframework.kafka.common.consumer.telemetry.impl;

import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerTelemetry;
import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerTelemetryConfig;
import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.Properties;

public class DefaultKafkaConsumerTelemetryFactory implements KafkaConsumerTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("kafka-listener");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultKafkaConsumerMetricsFactory, DefaultKafkaConsumerLoggerFactory> signals;

    public DefaultKafkaConsumerTelemetryFactory(@Nullable Tracer tracer,
                                                @Nullable MeterRegistry meterRegistry,
                                                @Nullable DefaultKafkaConsumerLoggerFactory loggerFactory,
                                                @Nullable DefaultKafkaConsumerMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultKafkaConsumerMetricsFactory.INSTANCE), NoopKafkaConsumerMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultKafkaConsumerLoggerFactory.INSTANCE), NoopKafkaConsumerLoggerFactory.INSTANCE
        );
    }

    @Override
    public KafkaConsumerTelemetry get(String listenerConfig, String listenerCanonicalName, Properties driverProperties, KafkaConsumerTelemetryConfig config) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopKafkaConsumerTelemetry.INSTANCE;
        }
        return build(
            listenerConfig, listenerCanonicalName, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config),
            driverProperties
        );
    }

    protected KafkaConsumerTelemetry build(String listenerConfig,
                                           String listenerCanonicalName,
                                           KafkaConsumerTelemetryConfig config,
                                           Tracer tracer,
                                           MeterRegistry meterRegistry,
                                           DefaultKafkaConsumerMetricsFactory metricsFactory,
                                           DefaultKafkaConsumerLoggerFactory loggerFactory,
                                           Properties driverProperties) {
        return new DefaultKafkaConsumerTelemetry(listenerConfig, listenerCanonicalName, config, tracer, meterRegistry, metricsFactory, loggerFactory, driverProperties);
    }
}
