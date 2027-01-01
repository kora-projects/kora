package io.koraframework.http.client.common.telemetry.impl;

import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.HttpClientResponse;
import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.semconv.HttpAttributes;
import io.opentelemetry.semconv.ServerAttributes;
import io.opentelemetry.semconv.UrlAttributes;
import io.opentelemetry.semconv.incubating.UrlIncubatingAttributes;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class DefaultHttpClientMetricsFactory {

    public static final DefaultHttpClientMetricsFactory INSTANCE = new DefaultHttpClientMetricsFactory();

    public DefaultHttpClientMetrics create(DefaultHttpClientTelemetry.TelemetryContext context) {
        return new DefaultHttpClientMetrics(context);
    }

    public static class DefaultHttpClientMetrics {

        public record DurationKey(int statusCode,
                                  String method,
                                  @Nullable String host,
                                  @Nullable String scheme,
                                  int port,
                                  String target,
                                  @Nullable Class<? extends Throwable> errorType,
                                  @Nullable Tags extraTags) {

            public DurationKey withExtraTags(Tags tags) {
                return new DurationKey(statusCode, method, host, scheme, port, target, errorType, tags);
            }
        }

        protected final ConcurrentHashMap<DurationKey, Timer> requestDurationCache = new ConcurrentHashMap<>();

        protected final DefaultHttpClientTelemetry.TelemetryContext context;

        public DefaultHttpClientMetrics(DefaultHttpClientTelemetry.TelemetryContext context) {
            this.context = context;
        }

        public void recordFailure(HttpClientRequest rq, Throwable exception, long processingTimeNanos) {
            var key = createMetricClientDurationKey(rq, null, exception);
            var meter = this.requestDurationCache.computeIfAbsent(key, _ -> createMetricClientDuration(key, rq, null, exception).register(context.meterRegistry()));
            meter.record(processingTimeNanos, TimeUnit.NANOSECONDS);
        }

        public void recordSuccess(HttpClientRequest rq, HttpClientResponse rs, long processingTimeNanos) {
            var key = createMetricClientDurationKey(rq, rs, null);
            var meter = this.requestDurationCache.computeIfAbsent(key, _ -> createMetricClientDuration(key, rq, rs, null).register(context.meterRegistry()));
            meter.record(processingTimeNanos, TimeUnit.NANOSECONDS);
        }

        protected DurationKey createMetricClientDurationKey(HttpClientRequest rq,
                                                            @Nullable HttpClientResponse rs,
                                                            @Nullable Throwable exception) {
            var code = (rs == null) ? -1 : rs.code();
            if (exception instanceof CompletionException ce && ce.getCause() != null) {
                exception = ce.getCause();
            }
            var errorType = (exception == null) ? null : exception.getClass();
            return new DurationKey(code, rq.method(), rq.uri().getHost(), rq.uri().getScheme(), DefaultHttpClientTelemetry.getPort(rq.uri()), rq.uriTemplate(), errorType, null);
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Timer.Builder createMetricClientDuration(DurationKey metricKey,
                                                           HttpClientRequest request,
                                                           @Nullable HttpClientResponse rs,
                                                           @Nullable Throwable throwable) {
            var tags = Tags.of(
                HttpAttributes.HTTP_REQUEST_METHOD.getKey(), request.method(),
                HttpAttributes.HTTP_RESPONSE_STATUS_CODE.getKey(), Integer.toString(metricKey.statusCode()),
                UrlIncubatingAttributes.URL_TEMPLATE.getKey(), request.uriTemplate(),
                DefaultHttpClientTelemetry.SYSTEM_CONFIG_PATH, this.context.clientConfigPath(),
                DefaultHttpClientTelemetry.SYSTEM_NAME_SIMPLE, this.context.clientSimpleName(),
                DefaultHttpClientTelemetry.SYSTEM_NAME_CANONICAL, this.context.clientCanonicalName());
            if (request.uri().getHost() != null) {
                tags = tags.and(ServerAttributes.SERVER_ADDRESS.getKey(), request.uri().getHost());
            }
            if (request.uri().getScheme() != null) {
                tags = tags.and(UrlAttributes.URL_SCHEME.getKey(), request.uri().getScheme());
            }
            if (metricKey.port() != -1) {
                tags = tags.and(ServerAttributes.SERVER_PORT.getKey(), Integer.toString(metricKey.port()));
            }
            tags = tags
                .and(MetricTags.errorType(metricKey.errorType()))
                .and(MetricTags.configured(this.context.config().metrics()))
                .and(metricKey.extraTags());

            return Timer.builder("http.client.request.duration")
                .serviceLevelObjectives(this.context.config().metrics().slo())
                .tags(tags);
        }
    }
}
