package io.koraframework.camunda.engine.bpmn.telemetry.impl;

import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class DefaultCamundaEngineMetricsFactory {

    public static final DefaultCamundaEngineMetricsFactory INSTANCE = new DefaultCamundaEngineMetricsFactory();

    public DefaultCamundaEngineMetrics create(DefaultCamundaEngineTelemetry.TelemetryContext context, String javaDelegateName) {
        return new DefaultCamundaEngineMetrics(context, javaDelegateName);
    }

    public static class DefaultCamundaEngineMetrics {

        public record DurationKey(@Nullable Class<? extends Throwable> errorType,
                                  @Nullable Tags extraTags) {

            public DurationKey withExtraTags(Tags tags) {
                return new DurationKey(errorType, tags);
            }
        }

        protected final ConcurrentHashMap<DurationKey, Timer> durationCache = new ConcurrentHashMap<>();

        protected final DefaultCamundaEngineTelemetry.TelemetryContext context;
        protected final String javaDelegateName;

        public DefaultCamundaEngineMetrics(DefaultCamundaEngineTelemetry.TelemetryContext context, String javaDelegateName) {
            this.context = context;
            this.javaDelegateName = javaDelegateName;
        }

        public void record(@Nullable Throwable throwable, long processingTimeNanos) {
            var key = new DurationKey(throwable == null ? null : throwable.getClass(), null);
            var meter = this.durationCache.computeIfAbsent(key, _ -> createDuration(key).register(context.meterRegistry()));
            meter.record(processingTimeNanos, TimeUnit.NANOSECONDS);
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Timer.Builder createDuration(DurationKey metricKey) {
            var tags = Tags.of("camunda.delegate", this.javaDelegateName)
                .and(MetricTags.errorType(metricKey.errorType()))
                .and(MetricTags.configured(this.context.config().metrics()))
                .and(metricKey.extraTags());

            return Timer.builder("camunda.engine.delegate.duration")
                .serviceLevelObjectives(this.context.config().metrics().slo())
                .tags(tags);
        }
    }
}
