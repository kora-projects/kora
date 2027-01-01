package io.koraframework.jms.telemetry.impl;

import io.koraframework.jms.telemetry.JmsConsumerTelemetry;
import io.koraframework.jms.telemetry.JmsConsumerTelemetryConfig;
import io.koraframework.jms.telemetry.JmsConsumerTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultJmsConsumerTelemetryFactory implements JmsConsumerTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("jms-consumer");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultJmsConsumerMetricsFactory, DefaultJmsConsumerLoggerFactory> signals;

    public DefaultJmsConsumerTelemetryFactory(@Nullable Tracer tracer,
                                              @Nullable MeterRegistry meterRegistry,
                                              @Nullable DefaultJmsConsumerLoggerFactory loggerFactory,
                                              @Nullable DefaultJmsConsumerMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultJmsConsumerMetricsFactory.INSTANCE), NoopJmsConsumerMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultJmsConsumerLoggerFactory.INSTANCE), NoopJmsConsumerLoggerFactory.INSTANCE
        );
    }

    @Override
    public JmsConsumerTelemetry get(JmsConsumerTelemetryConfig config, String queueName) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopJmsConsumerTelemetry.INSTANCE;
        }
        return build(
            queueName, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected JmsConsumerTelemetry build(String queueName,
                                         JmsConsumerTelemetryConfig config,
                                         Tracer tracer,
                                         MeterRegistry meterRegistry,
                                         DefaultJmsConsumerMetricsFactory metricsFactory,
                                         DefaultJmsConsumerLoggerFactory loggerFactory) {
        return new DefaultJmsConsumerTelemetry(queueName, config, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
