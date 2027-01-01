package io.koraframework.scheduling.common.telemetry.impl;

import io.koraframework.scheduling.common.SchedulingJobConfig;
import io.koraframework.scheduling.common.telemetry.SchedulingJobTelemetryConfig;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetryConfig;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultSchedulingTelemetryFactory implements SchedulingTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("scheduling-telemetry");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final SchedulingTelemetryConfig config;
    private final TelemetrySignals<DefaultSchedulingMetricsFactory, DefaultSchedulingLoggerFactory> signals;

    public DefaultSchedulingTelemetryFactory(SchedulingTelemetryConfig config,
                                             @Nullable Tracer tracer,
                                             @Nullable MeterRegistry meterRegistry,
                                             @Nullable DefaultSchedulingLoggerFactory loggerFactory,
                                             @Nullable DefaultSchedulingMetricsFactory metricsFactory) {
        this.config = config;
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultSchedulingMetricsFactory.INSTANCE), NoopSchedulingMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultSchedulingLoggerFactory.INSTANCE), NoopSchedulingLoggerFactory.INSTANCE
        );
    }

    @Override
    public SchedulingTelemetry get(String schedulerType, @Nullable String jobConfigPath, SchedulingJobConfig.@Nullable JobTelemetryConfig jobTelemetryConfig, Class<?> jobClass, String jobMethod) {
        var config = new SchedulingJobTelemetryConfig(this.config, jobTelemetryConfig);

        if (!this.signals.isAnyEnabled(config)) {
            return new NoopSchedulingTelemetry(jobClass, jobMethod);
        }
        return build(
            schedulerType, jobConfigPath, jobClass, jobMethod, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.loggerFactory(config),
            this.signals.metricsFactory(config)
        );
    }

    protected SchedulingTelemetry build(String schedulerType,
                                        @Nullable String jobConfigPath,
                                        Class<?> jobClass,
                                        String jobMethod,
                                        SchedulingTelemetryConfig config,
                                        Tracer tracer,
                                        MeterRegistry meterRegistry,
                                        DefaultSchedulingLoggerFactory loggerFactory,
                                        DefaultSchedulingMetricsFactory metricsFactory) {
        return new DefaultSchedulingTelemetry(schedulerType, jobConfigPath, jobClass, jobMethod, config, tracer, meterRegistry, loggerFactory, metricsFactory);
    }
}
