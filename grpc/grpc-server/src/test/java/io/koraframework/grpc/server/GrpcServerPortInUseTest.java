package io.koraframework.grpc.server;

import io.grpc.InsecureServerCredentials;
import io.grpc.okhttp.OkHttpServerBuilder;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GrpcServerPortInUseTest {

    @Test
    void startOnOccupiedPortReportsPortInUse() throws Exception {
        try (var occupied = new ServerSocket(0)) {
            var port = occupied.getLocalPort();
            var config = Mockito.mock(GrpcServerConfig.class);
            Mockito.when(config.port()).thenReturn(port);
            var server = new GrpcServer(() -> OkHttpServerBuilder.forPort(port, InsecureServerCredentials.create()), () -> config);

            assertThatThrownBy(server::init)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("gRPC server failed to start on port '%s': port is already in use; stop the other process or configure a different port", port)
                .hasCauseInstanceOf(BindException.class);
        }
    }

    @Test
    void startOnUnavailableAddressReportsBindError() {
        var config = Mockito.mock(GrpcServerConfig.class);
        Mockito.when(config.port()).thenReturn(8090);
        var address = new InetSocketAddress("192.0.2.1", 8090);
        var server = new GrpcServer(() -> OkHttpServerBuilder.forPort(address, InsecureServerCredentials.create()), () -> config);

        assertThatThrownBy(server::init)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("assign requested address")
            .hasMessageNotContaining("already in use")
            .hasCauseInstanceOf(BindException.class);
    }
}
