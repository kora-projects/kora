package io.koraframework.s3.client.aws.telemetry.impl;

import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.semconv.incubating.AwsIncubatingAttributes;
import io.opentelemetry.semconv.incubating.RpcIncubatingAttributes;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

public class DefaultAwsS3ClientMetricsFactory {

    public static final DefaultAwsS3ClientMetricsFactory INSTANCE = new DefaultAwsS3ClientMetricsFactory();

    public DefaultAwsS3ClientMetrics create(DefaultAwsS3ClientTelemetry.TelemetryContext context) {
        return new DefaultAwsS3ClientMetrics(context);
    }

    public static class DefaultAwsS3ClientMetrics {

        public record DurationKey(String operation,
                                  String bucket,
                                  @Nullable Class<? extends Throwable> errorType,
                                  @Nullable Tags extraTags) {

            public DurationKey withExtraTags(Tags tags) {
                return new DurationKey(operation, bucket, errorType, tags);
            }
        }

        protected final ConcurrentMap<DurationKey, Timer> requestDurationCache = new ConcurrentHashMap<>();

        protected final DefaultAwsS3ClientTelemetry.TelemetryContext context;

        public DefaultAwsS3ClientMetrics(DefaultAwsS3ClientTelemetry.TelemetryContext context) {
            this.context = context;
        }

        public void record(String operation, String bucket, @Nullable Throwable error, long startedRequestInNanos) {
            var took = System.nanoTime() - startedRequestInNanos;
            var key = createMetricDurationKey(operation, bucket, error);
            var meter = this.requestDurationCache.computeIfAbsent(key, _ -> createMetricClientDuration(key, operation, bucket, error).register(context.meterRegistry()));
            meter.record(took, TimeUnit.NANOSECONDS);
        }

        protected DurationKey createMetricDurationKey(String operation, String bucket, @Nullable Throwable error) {
            if (error instanceof CompletionException ce && ce.getCause() != null) {
                error = ce.getCause();
            }
            var errorType = error == null ? null : error.getClass();
            return new DurationKey(operation, bucket, errorType, null);
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Timer.Builder createMetricClientDuration(DurationKey metricKey,
                                                           String operation,
                                                           String bucket,
                                                           @Nullable Throwable error) {
            var tags = Tags.of(RpcIncubatingAttributes.RPC_SYSTEM_NAME.getKey(), "s3")
                .and(MetricTags.configured(this.context.config().metrics()))
                .and(
                    RpcIncubatingAttributes.RPC_METHOD.getKey(), metricKey.operation(),
                    AwsIncubatingAttributes.AWS_S3_BUCKET.getKey(), metricKey.bucket(),
                    DefaultAwsS3ClientTelemetry.SYSTEM_CONFIG_PATH, this.context.clientConfigPath(),
                    DefaultAwsS3ClientTelemetry.SYSTEM_NAME_SIMPLE, this.context.clientSimpleName(),
                    DefaultAwsS3ClientTelemetry.SYSTEM_NAME_CANONICAL, this.context.clientCanonicalName())
                .and(MetricTags.errorType(metricKey.errorType()))
                .and(metricKey.extraTags());

            return Timer.builder("rpc.client.call.duration")
                .serviceLevelObjectives(this.context.config().metrics().slo())
                .tags(tags);
        }
    }
}
