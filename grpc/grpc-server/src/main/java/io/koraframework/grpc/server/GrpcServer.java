package io.koraframework.grpc.server;

import io.grpc.ForwardingServerBuilder;
import io.grpc.Server;
import io.koraframework.application.graph.Lifecycle;
import io.koraframework.application.graph.ValueOf;
import io.koraframework.common.readiness.ReadinessProbe;
import io.koraframework.common.readiness.ReadinessProbeFailure;
import io.koraframework.common.util.TimeUtils;
import io.koraframework.logging.common.arg.StructuredArgument;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.BindException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class GrpcServer implements Lifecycle, ReadinessProbe {

    private static final Logger logger = LoggerFactory.getLogger(GrpcServer.class);

    private final ValueOf<ForwardingServerBuilder<?>> serverBuilder;
    private final ValueOf<GrpcServerConfig> config;

    private final AtomicReference<GrpcServerState> state = new AtomicReference<>(GrpcServerState.INIT);

    @Nullable
    private Server server;

    public GrpcServer(ValueOf<ForwardingServerBuilder<?>> serverBuilder,
                      ValueOf<GrpcServerConfig> config) {
        this.serverBuilder = serverBuilder;
        this.config = config;
    }

    @Override
    public void init() {
        try {
            logger.debug("Starting gRPC Server...");
            final long started = TimeUtils.started();

            var builder = serverBuilder.get();
            this.server = builder.build();
            this.server.start();
            this.state.set(GrpcServerState.RUN);
            final int port = this.server.getPort();
            var data = StructuredArgument.marker("port", port);
            logger.info(data, "gRPC Server started on port {} in {}", port, TimeUtils.tookForLogging(started));
        } catch (IOException e) {
            var cause = e instanceof BindException && String.valueOf(e.getMessage()).contains("already in use") ? e : e.getCause();
            if (cause instanceof BindException be) {
                throw new IllegalStateException("gRPC server failed to start on port '%s': port is already in use; stop the other process or configure a different port".formatted(config.get().port()), be);
            } else {
                throw new IllegalStateException("gRPC server failed to start on port '%s': %s; check server config, service initialization, and network binding".formatted(config.get().port(), e.getMessage()), e);
            }
        }
    }

    @Override
    public void release() {
        final long started = TimeUtils.started();
        state.set(GrpcServerState.SHUTDOWN);

        if (server != null) {
            logger.debug("gRPC Server stopping...");

            server.shutdown();
            final Duration shutdownAwait = config.get().shutdownWait();
            try {
                logger.debug("gRPC Server awaiting graceful shutdown...");
                if (!server.awaitTermination(shutdownAwait.toMillis(), TimeUnit.MILLISECONDS)) {
                    logger.warn("gRPC Server failed completing graceful shutdown in {}", shutdownAwait);
                    server.shutdownNow();
                }
            } catch (InterruptedException e) {
                logger.warn("gRPC Server failed completing graceful shutdown in {}", shutdownAwait, e);
                server.shutdownNow();
            }
            server = null;
            logger.info("gRPC Server stopped in {}", TimeUtils.tookForLogging(started));
        }
    }

    @Override
    public ReadinessProbeFailure probe() {
        return switch (this.state.get()) {
            case INIT -> new ReadinessProbeFailure("GRPC Server init");
            case RUN -> null;
            case SHUTDOWN -> new ReadinessProbeFailure("GRPC Server shutdown");
        };
    }

    private enum GrpcServerState {
        INIT, RUN, SHUTDOWN
    }
}
