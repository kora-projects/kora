package io.koraframework.scheduling.common.telemetry.impl;

import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.semconv.CodeAttributes;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class DefaultSchedulingMetricsFactory {

    public static final DefaultSchedulingMetricsFactory INSTANCE = new DefaultSchedulingMetricsFactory();

    public DefaultSchedulingMetrics create(DefaultSchedulingTelemetry.TelemetryContext context) {
        return new DefaultSchedulingMetrics(context);
    }

    public static class DefaultSchedulingMetrics {

        public record DurationKey(@Nullable Class<? extends Throwable> errorType,
                                  @Nullable Tags extraTags) {

            public DurationKey withExtraTags(Tags tags) {
                return new DurationKey(errorType, tags);
            }
        }

        protected final ConcurrentHashMap<DurationKey, Timer> durationCache = new ConcurrentHashMap<>();

        protected final DefaultSchedulingTelemetry.TelemetryContext context;

        public DefaultSchedulingMetrics(DefaultSchedulingTelemetry.TelemetryContext context) {
            this.context = context;
        }

        public void record(@Nullable Throwable throwable, long durationInNanos) {
            var key = new DurationKey(throwable == null ? null : throwable.getClass(), null);
            var meter = this.durationCache.computeIfAbsent(key, _ -> createDuration(key).register(this.context.meterRegistry()));
            meter.record(durationInNanos, TimeUnit.NANOSECONDS);
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Timer.Builder createDuration(DurationKey metricKey) {
            var tags = Tags.of(
                DefaultSchedulingTelemetry.SCHEDULING_SYSTEM, this.context.schedulerType(),
                CodeAttributes.CODE_FUNCTION_NAME.getKey(), this.context.jobName(),
                DefaultSchedulingTelemetry.SYSTEM_NAME_SIMPLE, this.context.jobSimpleName(),
                DefaultSchedulingTelemetry.SYSTEM_NAME_CANONICAL, this.context.jobCanonicalName());
            if (this.context.jobConfigPath() != null) {
                tags = tags.and(DefaultSchedulingTelemetry.SYSTEM_CONFIG_PATH, this.context.jobConfigPath());
            }
            tags = tags
                .and(MetricTags.errorType(metricKey.errorType()))
                .and(MetricTags.configured(this.context.config().metrics()))
                .and(metricKey.extraTags());

            return Timer.builder("scheduling.job.duration")
                .serviceLevelObjectives(this.context.config().metrics().slo())
                .tags(tags);
        }
    }
}
