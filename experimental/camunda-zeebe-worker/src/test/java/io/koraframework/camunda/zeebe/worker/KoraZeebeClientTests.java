package io.koraframework.camunda.zeebe.worker;

import io.camunda.client.impl.CamundaClientBuilderImpl;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.MethodDescriptor;
import io.grpc.okhttp.OkHttpChannelBuilder;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.net.URI;
import java.nio.file.NoSuchFileException;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KoraZeebeClientTests {

    @Test
    void startFailureKeepsOriginalException() {
        var failure = new IllegalStateException("Token can't be read", new NoSuchFileException("/var/run/zeebe/token"));
        var interceptor = new ClientInterceptor() {
            @Override
            public <Q, R> ClientCall<Q, R> interceptCall(MethodDescriptor<Q, R> method, CallOptions callOptions, Channel next) {
                throw failure;
            }
        };
        var clientConfig = Mockito.mock(ZeebeClientConfig.class);
        Mockito.when(clientConfig.initializationFailTimeout()).thenReturn(Duration.ofSeconds(5));
        var clientConfiguration = (CamundaClientBuilderImpl) new CamundaClientBuilderImpl()
            .grpcAddress(URI.create("http://localhost:26500"))
            .preferRestOverGrpc(false);
        var channel = OkHttpChannelBuilder.forAddress("localhost", 26500)
            .usePlaintext()
            .intercept(interceptor)
            .build();
        var client = new KoraZeebeClient(clientConfig, clientConfiguration, channel);

        try {
            assertThatThrownBy(client::init)
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Token can't be read")
                .hasCause(failure)
                .hasRootCauseInstanceOf(NoSuchFileException.class);
        } finally {
            client.release();
            channel.shutdownNow();
        }
    }
}
