package io.koraframework.camunda.zeebe.worker.telemetry.impl;

import io.camunda.client.api.response.ActivatedJob;
import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.semconv.ErrorAttributes;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

public class DefaultZeebeWorkerMetricsFactory {

    public static final DefaultZeebeWorkerMetricsFactory INSTANCE = new DefaultZeebeWorkerMetricsFactory();

    public DefaultZeebeWorkerMetrics create(DefaultZeebeWorkerTelemetry.TelemetryContext context) {
        return new DefaultZeebeWorkerMetrics(context);
    }

    public static class DefaultZeebeWorkerMetrics {

        public record DurationKey(String workerType,
                                  String jobType,
                                  @Nullable Class<? extends Throwable> errorType,
                                  boolean failedByUser,
                                  @Nullable Tags extraTags) {

            public DurationKey withExtraTags(Tags tags) {
                return new DurationKey(workerType, jobType, errorType, failedByUser, tags);
            }
        }

        protected final ConcurrentMap<DurationKey, Timer> durationCache = new ConcurrentHashMap<>();

        protected final DefaultZeebeWorkerTelemetry.TelemetryContext context;

        public DefaultZeebeWorkerMetrics(DefaultZeebeWorkerTelemetry.TelemetryContext context) {
            this.context = context;
        }

        public void record(ActivatedJob job, @Nullable Throwable error, boolean failedByUser, long processingTimeNanos) {
            var key = createDurationKey(job, error, failedByUser);
            var meter = this.durationCache.computeIfAbsent(key, _ -> createDuration(key).register(context.meterRegistry()));
            meter.record(processingTimeNanos, TimeUnit.NANOSECONDS);
        }

        protected DurationKey createDurationKey(ActivatedJob job, @Nullable Throwable error, boolean failedByUser) {
            if (error instanceof CompletionException ce && ce.getCause() != null) {
                error = ce.getCause();
            }
            var errorType = error == null ? null : error.getClass();
            return new DurationKey(this.context.workerType(), job.getType(), errorType, failedByUser, null);
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Timer.Builder createDuration(DurationKey metricKey) {
            var errorType = metricKey.errorType() == null && metricKey.failedByUser()
                ? Tag.of(ErrorAttributes.ERROR_TYPE.getKey(), "ErrorStep")
                : MetricTags.errorType(metricKey.errorType());
            var tags = Tags.of(
                    "job.name", metricKey.workerType(),
                    "job.type", metricKey.jobType())
                .and(errorType)
                .and(MetricTags.configured(this.context.config().metrics()))
                .and(metricKey.extraTags());

            return Timer.builder("zeebe.worker.handler.duration")
                .serviceLevelObjectives(this.context.config().metrics().slo())
                .tags(tags);
        }
    }
}
