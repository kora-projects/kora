package io.koraframework.camunda.zeebe.worker;

import io.camunda.client.impl.CamundaClientBuilderImpl;
import io.camunda.zeebe.gateway.protocol.GatewayOuterClass.TopologyResponse;
import io.grpc.ClientCall;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KoraZeebeClientTests {

    @Test
    void initFailureOnTopologyWithoutBrokersKeepsCause() throws Exception {
        var channel = mock(ManagedChannel.class);
        when(channel.newCall(any(), any())).thenAnswer(_ -> new EmptyTopologyCall());
        when(channel.awaitTermination(anyLong(), any())).thenReturn(true);
        var clientConfig = mock(ZeebeClientConfig.class);
        when(clientConfig.initializationFailTimeout()).thenReturn(Duration.ofSeconds(10));
        var clientConfiguration = (CamundaClientBuilderImpl) new CamundaClientBuilderImpl().preferRestOverGrpc(false);
        var client = new KoraZeebeClient(clientConfig, clientConfiguration, channel);
        try {
            assertThatThrownBy(client::init)
                .isExactlyInstanceOf(RuntimeException.class)
                .hasMessageStartingWith("ZeebeClient topology is unavailable for gRPC URL")
                .cause()
                .isInstanceOf(IllegalStateException.class);
        } finally {
            client.release();
        }
    }

    private static final class EmptyTopologyCall extends ClientCall<Object, Object> {

        private Listener<Object> listener;

        @Override
        public void start(Listener<Object> responseListener, Metadata headers) {
            this.listener = responseListener;
        }

        @Override
        public void request(int numMessages) {}

        @Override
        public void cancel(@Nullable String message, @Nullable Throwable cause) {}

        @Override
        public void halfClose() {
            this.listener.onMessage(TopologyResponse.getDefaultInstance());
            this.listener.onClose(Status.OK, new Metadata());
        }

        @Override
        public void sendMessage(Object message) {}
    }
}
