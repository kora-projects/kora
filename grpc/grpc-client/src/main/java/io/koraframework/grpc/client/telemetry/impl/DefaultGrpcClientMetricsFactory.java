package io.koraframework.grpc.client.telemetry.impl;

import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.semconv.ServerAttributes;
import io.opentelemetry.semconv.incubating.RpcIncubatingAttributes;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

public class DefaultGrpcClientMetricsFactory {

    public static final DefaultGrpcClientMetricsFactory INSTANCE = new DefaultGrpcClientMetricsFactory();

    public DefaultGrpcClientMetrics create(DefaultGrpcClientTelemetry.TelemetryContext context) {
        return new DefaultGrpcClientMetrics(context);
    }

    public static class DefaultGrpcClientMetrics {

        public record DurationKey(String method,
                                  String service,
                                  String serverAddress,
                                  int serverPort,
                                  Status.Code statusCode,
                                  @Nullable Class<? extends Throwable> errorType,
                                  @Nullable Tags extraTags) {

            public DurationKey withExtraTags(Tags tags) {
                return new DurationKey(method, service, serverAddress, serverPort, statusCode, errorType, tags);
            }
        }

        protected final ConcurrentMap<DurationKey, Timer> durationCache = new ConcurrentHashMap<>();

        protected final DefaultGrpcClientTelemetry.TelemetryContext context;

        public DefaultGrpcClientMetrics(DefaultGrpcClientTelemetry.TelemetryContext context) {
            this.context = context;
        }

        public void record(MethodDescriptor<?, ?> method, @Nullable Status status, @Nullable Throwable error, long processingTimeNanos) {
            var key = createDurationKey(method, status, error);
            var meter = this.durationCache.computeIfAbsent(key, _ -> createDuration(key).register(context.meterRegistry()));
            meter.record(processingTimeNanos, TimeUnit.NANOSECONDS);
        }

        protected DurationKey createDurationKey(MethodDescriptor<?, ?> method, @Nullable Status status, @Nullable Throwable error) {
            if (error instanceof CompletionException ce && ce.getCause() != null) {
                error = ce.getCause();
            }
            var statusCode = status == null ? Status.Code.UNKNOWN : status.getCode();
            var errorType = error == null ? null : error.getClass();
            var serverPort = this.context.uri().getPort();
            if (serverPort == -1) {
                serverPort = 80;
            }
            return new DurationKey(
                Objects.requireNonNullElse(method.getBareMethodName(), ""),
                Objects.requireNonNullElse(this.context.service().getName(), "GrpcService"),
                this.context.uri().getHost(),
                serverPort,
                statusCode,
                errorType,
                null
            );
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Timer.Builder createDuration(DurationKey metricKey) {
            var tags = Tags.of(
                    RpcIncubatingAttributes.RPC_SYSTEM_NAME.getKey(), RpcIncubatingAttributes.RpcSystemNameIncubatingValues.GRPC,
                    RpcIncubatingAttributes.RPC_SERVICE.getKey(), metricKey.service(),
                    RpcIncubatingAttributes.RPC_METHOD.getKey(), metricKey.method(),
                    RpcIncubatingAttributes.RPC_RESPONSE_STATUS_CODE.getKey(), metricKey.statusCode().name(),
                    ServerAttributes.SERVER_ADDRESS.getKey(), metricKey.serverAddress(),
                    ServerAttributes.SERVER_PORT.getKey(), String.valueOf(metricKey.serverPort()))
                .and(MetricTags.errorType(metricKey.errorType()))
                .and(MetricTags.configured(this.context.config().metrics()))
                .and(metricKey.extraTags());

            return Timer.builder("rpc.client.call.duration")
                .serviceLevelObjectives(this.context.config().metrics().slo())
                .tags(tags);
        }
    }
}
