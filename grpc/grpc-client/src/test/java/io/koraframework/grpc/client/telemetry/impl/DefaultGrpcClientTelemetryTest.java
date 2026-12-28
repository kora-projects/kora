package io.koraframework.grpc.client.telemetry.impl;

import io.grpc.CallOptions;
import io.grpc.MethodDescriptor;
import io.grpc.ServiceDescriptor;
import io.koraframework.grpc.client.telemetry.GrpcClientTelemetryConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.semconv.ServerAttributes;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DefaultGrpcClientTelemetryTest {

    private static final GrpcClientTelemetryConfig CONFIG = new GrpcClientTelemetryConfig() {
        @Override
        public GrpcClientLoggingConfig logging() {
            return new GrpcClientLoggingConfig() {};
        }

        @Override
        public GrpcClientMetricsConfig metrics() {
            return new GrpcClientMetricsConfig() {
                @Override
                public boolean enabled() {
                    return true;
                }
            };
        }

        @Override
        public GrpcClientTracingConfig tracing() {
            return new GrpcClientTracingConfig() {};
        }
    };

    @ParameterizedTest
    @CsvSource({
        "http://localhost, 80",
        "https://localhost, 443",
        "https://localhost:8443, 8443",
    })
    void spanAndMetricReportPortOfTheUrl(String url, long expectedPort) {
        var method = MethodDescriptor.newBuilder(mock(), mock())
            .setType(MethodDescriptor.MethodType.UNARY)
            .setFullMethodName("Service/method")
            .build();
        var registry = new SimpleMeterRegistry();
        try (var tracerProvider = SdkTracerProvider.builder().build()) {
            var telemetry = new DefaultGrpcClientTelemetryFactory(tracerProvider.get("test"), registry, null, null)
                .get(CONFIG, new ServiceDescriptor("Service"), URI.create(url));

            var observation = telemetry.observe(method, CallOptions.DEFAULT);
            observation.end();

            assertThat(((ReadableSpan) observation.span()).getAttribute(ServerAttributes.SERVER_PORT)).isEqualTo(expectedPort);
            assertThat(registry.get("rpc.client.call.duration").timer().getId().getTag("server.port")).isEqualTo(String.valueOf(expectedPort));
        }
    }
}
