package io.koraframework.grpc.client.telemetry;

import io.grpc.*;
import io.grpc.okhttp.OkHttpChannelBuilder;
import io.grpc.okhttp.OkHttpServerBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.ServerCalls;
import io.grpc.stub.StreamObserver;
import io.koraframework.grpc.client.telemetry.impl.DefaultGrpcClientTelemetryFactory;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class GrpcClientTelemetryTest {

    private static final MethodDescriptor.Marshaller<String> MARSHALLER = new MethodDescriptor.Marshaller<>() {
        @Override
        public InputStream stream(String value) {
            return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public String parse(InputStream stream) {
            try {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    };

    private static final MethodDescriptor<String, String> METHOD = MethodDescriptor.newBuilder(MARSHALLER, MARSHALLER)
        .setType(MethodDescriptor.MethodType.UNARY)
        .setFullMethodName("Service/unary")
        .build();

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

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final SpanProcessor spanProcessor = mock(SpanProcessor.class);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final CountDownLatch closed = new CountDownLatch(1);
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() throws IOException {
        when(spanProcessor.isEndRequired()).thenReturn(true);
        server = OkHttpServerBuilder.forPort(0, InsecureServerCredentials.create())
            .addService(ServerServiceDefinition.builder("Service")
                .addMethod(METHOD, ServerCalls.asyncUnaryCall((request, observer) -> {
                    observer.onNext("response");
                    observer.onCompleted();
                }))
                .build())
            .build()
            .start();
        channel = OkHttpChannelBuilder.forAddress("localhost", server.getPort()).usePlaintext().build();
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
        server.shutdownNow();
        executor.shutdownNow();
    }

    @Test
    void callIsRecordedOnceWhenResponseObserverThrows() throws Exception {
        call(channel, () -> {
            throw new IllegalStateException("onNext failure");
        });

        assertCallRecordedOnce();
    }

    @Test
    void callIsRecordedOnceWhenSendMessageThrows() throws Exception {
        var failing = ClientInterceptors.intercept(channel, new ClientInterceptor() {
            @Override
            public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next) {
                return new ForwardingClientCall.SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
                    @Override
                    public void sendMessage(ReqT message) {
                        throw new IllegalStateException("sendMessage failure");
                    }
                };
            }
        });

        assertThatThrownBy(() -> call(failing, () -> {})).hasMessage("sendMessage failure");

        assertCallRecordedOnce();
    }

    private void call(Channel target, Runnable onNext) {
        var telemetry = new DefaultGrpcClientTelemetryFactory(SdkTracerProvider.builder().addSpanProcessor(spanProcessor).build().get("test"), registry, null, null)
            .get(CONFIG, new ServiceDescriptor("Service"), URI.create("http://localhost"));
        var observed = ClientInterceptors.intercept(target, new GrpcClientTelemetryInterceptor(telemetry));

        ClientCalls.asyncUnaryCall(observed.newCall(METHOD, CallOptions.DEFAULT.withExecutor(executor)), "request", new StreamObserver<>() {
            @Override
            public void onNext(String value) {
                onNext.run();
            }

            @Override
            public void onError(Throwable t) {
                closed.countDown();
            }

            @Override
            public void onCompleted() {
                closed.countDown();
            }
        });
    }

    private void assertCallRecordedOnce() throws InterruptedException {
        assertThat(closed.await(5, TimeUnit.SECONDS)).isTrue();
        executor.shutdown();
        assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        assertThat(registry.get("rpc.client.call.duration").timers()).singleElement().extracting(Timer::count).isEqualTo(1L);
        var span = ArgumentCaptor.forClass(ReadableSpan.class);
        verify(spanProcessor).onEnd(span.capture());
        assertThat(span.getValue().toSpanData().getEvents()).filteredOn(event -> event.getName().equals("exception")).hasSize(1);
    }
}
