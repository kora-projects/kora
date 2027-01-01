package io.koraframework.jms.telemetry.impl;

import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.semconv.incubating.MessagingIncubatingAttributes;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class DefaultJmsConsumerMetricsFactory {

    public static final DefaultJmsConsumerMetricsFactory INSTANCE = new DefaultJmsConsumerMetricsFactory();

    public DefaultJmsConsumerMetrics create(DefaultJmsConsumerTelemetry.TelemetryContext context) {
        return new DefaultJmsConsumerMetrics(context);
    }

    public static class DefaultJmsConsumerMetrics {

        public record DurationKey(String destination,
                                  @Nullable Class<? extends Throwable> errorType,
                                  @Nullable Tags extraTags) {

            public DurationKey withExtraTags(Tags tags) {
                return new DurationKey(destination, errorType, tags);
            }
        }

        protected final ConcurrentHashMap<DurationKey, Timer> durationCache = new ConcurrentHashMap<>();
        protected final DefaultJmsConsumerTelemetry.TelemetryContext context;

        public DefaultJmsConsumerMetrics(DefaultJmsConsumerTelemetry.TelemetryContext context) {
            this.context = context;
        }

        public void recordEnd(String destination, @Nullable Throwable exception, long processingTimeNanos) {
            var key = createMetricConsumerDurationKey(destination, exception);
            var meter = this.durationCache.computeIfAbsent(key, _ -> createMetricConsumerDuration(key).register(this.context.meterRegistry()));
            meter.record(processingTimeNanos, TimeUnit.NANOSECONDS);
        }

        protected DurationKey createMetricConsumerDurationKey(String destination, @Nullable Throwable exception) {
            return new DurationKey(destination, exception == null ? null : exception.getClass(), null);
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Timer.Builder createMetricConsumerDuration(DurationKey metricKey) {
            var tags = Tags.of(
                    MessagingIncubatingAttributes.MESSAGING_SYSTEM.getKey(), MessagingIncubatingAttributes.MessagingSystemIncubatingValues.JMS,
                    MessagingIncubatingAttributes.MESSAGING_OPERATION_NAME.getKey(), "process",
                    MessagingIncubatingAttributes.MESSAGING_DESTINATION_NAME.getKey(), metricKey.destination())
                .and(MetricTags.errorType(metricKey.errorType()))
                .and(MetricTags.configured(this.context.config().metrics()))
                .and(metricKey.extraTags());

            return Timer.builder("messaging.process.duration")
                .serviceLevelObjectives(this.context.config().metrics().slo())
                .tags(tags);
        }
    }
}
