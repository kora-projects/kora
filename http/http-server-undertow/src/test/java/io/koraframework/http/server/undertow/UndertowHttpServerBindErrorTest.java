package io.koraframework.http.server.undertow;

import io.koraframework.http.server.common.HttpServerConfig;
import io.koraframework.http.server.common.telemetry.HttpServerTelemetryConfig;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UndertowHttpServerBindErrorTest {

    @Test
    void occupiedPortIsReportedAsInUse() throws Exception {
        try (var occupied = new ServerSocket(0)) {
            var port = occupied.getLocalPort();
            assertThatThrownBy(() -> server(port, "0.0.0.0").init())
                .hasMessage("HTTP server 'test' (Undertow) failed to start on port '%s': port is already in use; stop the other process or configure a different port".formatted(port));
        }
    }

    @Test
    void otherBindErrorIsNotReportedAsPortInUse() {
        assertThatThrownBy(() -> server(0, "192.0.2.1").init())
            .hasMessageContaining("assign requested address")
            .hasMessageNotContaining("already in use");
    }

    private static UndertowHttpServer server(int port, String host) {
        var config = new HttpServerConfig() {
            @Override
            public int port() {
                return port;
            }

            @Override
            public HttpServerTelemetryConfig telemetry() {
                return null;
            }
        };
        return new UndertowHttpServer("test", null, () -> exchange -> {}, null, () -> config, builder -> builder.addHttpListener(port, host));
    }
}
