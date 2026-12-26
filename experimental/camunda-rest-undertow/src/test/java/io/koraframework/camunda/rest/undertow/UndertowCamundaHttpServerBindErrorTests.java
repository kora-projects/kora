package io.koraframework.camunda.rest.undertow;

import io.koraframework.camunda.rest.CamundaRestConfig;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.net.ServerSocket;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UndertowCamundaHttpServerBindErrorTests {

    @Test
    void occupiedPortIsReportedAsInUse() throws Exception {
        try (var occupied = new ServerSocket(0)) {
            var port = occupied.getLocalPort();
            assertThatThrownBy(() -> server(port, "0.0.0.0").init())
                .hasMessage("Camunda HTTP Server (Undertow) failed to start, cause port '%s' is already in use".formatted(port));
        }
    }

    @Test
    void otherBindErrorIsNotReportedAsPortInUse() {
        assertThatThrownBy(() -> server(0, "192.0.2.1").init())
            .hasMessageContaining("assign requested address")
            .hasMessageNotContaining("already in use");
    }

    private static UndertowCamundaHttpServer server(int port, String host) {
        var config = Mockito.mock(CamundaRestConfig.class);
        Mockito.when(config.enabled()).thenReturn(true);
        Mockito.when(config.host()).thenReturn(host);
        Mockito.when(config.port()).thenReturn(port);
        return new UndertowCamundaHttpServer(() -> config, () -> exchange -> {});
    }
}
