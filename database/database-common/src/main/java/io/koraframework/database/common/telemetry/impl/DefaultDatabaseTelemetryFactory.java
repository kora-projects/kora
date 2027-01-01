package io.koraframework.database.common.telemetry.impl;

import io.koraframework.database.common.telemetry.DatabaseTelemetry;
import io.koraframework.database.common.telemetry.DatabaseTelemetryConfig;
import io.koraframework.database.common.telemetry.DatabaseTelemetryFactory;
import io.koraframework.micrometer.common.NoopMeterRegistry;
import io.koraframework.telemetry.common.TelemetrySignals;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.TracerProvider;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class DefaultDatabaseTelemetryFactory implements DatabaseTelemetryFactory {

    public static final Tracer NOOP_TRACER = TracerProvider.noop().get("database");
    public static final MeterRegistry NOOP_METER_REGISTRY = NoopMeterRegistry.INSTANCE;

    private final TelemetrySignals<DefaultDatabaseMetricsFactory, DefaultDatabaseLoggerFactory> signals;

    public DefaultDatabaseTelemetryFactory(@Nullable Tracer tracer,
                                           @Nullable MeterRegistry meterRegistry,
                                           @Nullable DefaultDatabaseLoggerFactory loggerFactory,
                                           @Nullable DefaultDatabaseMetricsFactory metricsFactory) {
        this.signals = new TelemetrySignals<>(
            tracer, NOOP_TRACER,
            meterRegistry, NOOP_METER_REGISTRY,
            Objects.requireNonNullElse(metricsFactory, DefaultDatabaseMetricsFactory.INSTANCE), NoopDatabaseMetricsFactory.INSTANCE,
            Objects.requireNonNullElse(loggerFactory, DefaultDatabaseLoggerFactory.INSTANCE), NoopDatabaseLoggerFactory.INSTANCE
        );
    }

    @Override
    public DatabaseTelemetry get(DatabaseTelemetryConfig config, String name, String dbType) {
        if (!this.signals.isAnyEnabled(config)) {
            return NoopDatabaseTelemetry.INSTANCE;
        }
        return build(
            name, dbType, config,
            this.signals.tracer(config),
            this.signals.meterRegistry(config),
            this.signals.metricsFactory(config),
            this.signals.loggerFactory(config)
        );
    }

    protected DatabaseTelemetry build(String name,
                                      String dbType,
                                      DatabaseTelemetryConfig config,
                                      Tracer tracer,
                                      MeterRegistry meterRegistry,
                                      DefaultDatabaseMetricsFactory metricsFactory,
                                      DefaultDatabaseLoggerFactory loggerFactory) {
        return new DefaultDatabaseTelemetry(config, name, dbType, tracer, meterRegistry, metricsFactory, loggerFactory);
    }
}
