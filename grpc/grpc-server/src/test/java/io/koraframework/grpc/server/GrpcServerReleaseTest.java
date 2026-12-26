package io.koraframework.grpc.server;

import io.grpc.ForwardingServerBuilder;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class GrpcServerReleaseTest {

    @Test
    void interruptedReleaseForcesShutdownAndKeepsInterruptStatus() {
        var hanging = new HangingServer();
        var server = new GrpcServer(() -> new SingleServerBuilder(hanging), () -> GrpcServerFactoryModuleTest.config(null));
        server.init();

        Thread.currentThread().interrupt();
        try {
            server.release();
            assertThat(hanging.isTerminated()).isTrue();
            assertThat(Thread.interrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private static final class SingleServerBuilder extends ForwardingServerBuilder<SingleServerBuilder> {

        private final Server server;

        private SingleServerBuilder(Server server) {
            this.server = server;
        }

        @Override
        protected ServerBuilder<?> delegate() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Server build() {
            return this.server;
        }
    }

    private static final class HangingServer extends Server {

        private final CountDownLatch terminated = new CountDownLatch(1);

        @Override
        public Server start() {
            return this;
        }

        @Override
        public Server shutdown() {
            return this;
        }

        @Override
        public Server shutdownNow() {
            this.terminated.countDown();
            return this;
        }

        @Override
        public boolean isShutdown() {
            return this.isTerminated();
        }

        @Override
        public boolean isTerminated() {
            return this.terminated.getCount() == 0;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
            return this.terminated.await(timeout, unit);
        }

        @Override
        public void awaitTermination() throws InterruptedException {
            this.terminated.await();
        }
    }
}
