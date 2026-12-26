package io.koraframework.grpc.server.telemetry.impl;

import io.grpc.Metadata;
import io.grpc.Status;
import io.koraframework.grpc.server.telemetry.GrpcServerObservation;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.semconv.ErrorAttributes;
import io.opentelemetry.semconv.incubating.RpcIncubatingAttributes;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public class DefaultGrpcServerObservation implements GrpcServerObservation {

    protected final long started = System.nanoTime();
    protected final DefaultGrpcServerTelemetry.TelemetryContext context;
    protected final String service;
    protected final String method;
    protected final Metadata requestHeaders;
    protected final Span span;
    protected final DefaultGrpcServerLoggerFactory.DefaultGrpcServerLogger logger;
    protected final DefaultGrpcServerMetricsFactory.DefaultGrpcServerMetrics metrics;

    protected volatile Object responseMessage;
    protected volatile Object requestMessage;
    protected volatile Throwable error;
    protected volatile Status status;
    protected final AtomicBoolean requestLogged = new AtomicBoolean();

    public DefaultGrpcServerObservation(DefaultGrpcServerTelemetry.TelemetryContext context,
                                        String service,
                                        String method,
                                        Metadata requestHeaders,
                                        Span span,
                                        DefaultGrpcServerLoggerFactory.DefaultGrpcServerLogger logger,
                                        DefaultGrpcServerMetricsFactory.DefaultGrpcServerMetrics metrics) {
        this.context = context;
        this.service = service;
        this.method = method;
        this.requestHeaders = requestHeaders;
        this.span = span;
        this.logger = logger;
        this.metrics = metrics;
    }

    @Override
    public void observeHeaders(Metadata headers) {
        W3CTraceContextPropagator.getInstance().inject(
            Context.root().with(this.span),
            headers,
            (carrier, key, value) -> carrier.put(Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER), value)
        );
    }

    @Override
    public void observeRequest(int numMessages) {}

    @SuppressWarnings("deprecation")
    @Override
    public void observeSendMessage(Object response) {
        this.span.addEvent("rpc.message", Attributes.of(
            RpcIncubatingAttributes.RPC_MESSAGE_TYPE, RpcIncubatingAttributes.RpcMessageTypeIncubatingValues.SENT
        ));
        this.responseMessage = response;
    }

    @Override
    public void observeClose(Status status, Metadata trailers) {
        if (status.getCause() != null) {
            this.observeError(status.getCause());
        } else if (!status.isOk()) {
            this.span.setStatus(StatusCode.ERROR);
        }
        this.span.setAttribute(RpcIncubatingAttributes.RPC_RESPONSE_STATUS_CODE, status.getCode().name());
        this.status = status;
    }

    @Override
    public void observeCancel() {
        this.logRequest();
    }

    @Override
    public void observeComplete() {}

    @Override
    public void observeHalfClosed() {}

    @SuppressWarnings("deprecation")
    @Override
    public void observeReceiveMessage(Object request) {
        this.span.addEvent("rpc.message", Attributes.of(
            RpcIncubatingAttributes.RPC_MESSAGE_TYPE, RpcIncubatingAttributes.RpcMessageTypeIncubatingValues.RECEIVED
        ));
        this.requestMessage = request;
        this.logRequest();
    }

    @Override
    public void observeReady() {}

    @Override
    public void observeStart() {
        if (!this.logger.logRequestBody()) {
            this.logRequest();
        }
    }

    protected void logRequest() {
        if (this.requestLogged.compareAndSet(false, true)) {
            this.logger.logRequest(service, method, requestHeaders, requestMessage);
        }
    }

    @Override
    public Span span() {
        return this.span;
    }

    @Override
    public void end() {
        var processingTimeNanos = System.nanoTime() - this.started;
        this.metrics.record(service, method, status, error, processingTimeNanos);
        this.closeSpan();
        this.logRequest();
        this.logger.logResponse(service, method, status, error, responseMessage, processingTimeNanos);
    }

    protected void closeSpan() {
        var error = this.error;
        var status = this.status;
        if (error == null) {
            if (status == null || status.isOk()) {
                this.span.setStatus(StatusCode.OK);
            }
        } else {
            this.span.setAttribute(ErrorAttributes.ERROR_TYPE, Objects.requireNonNullElseGet(error.getClass().getCanonicalName(), error.getClass()::getName));
        }
        this.span.end();
    }

    @Override
    public void observeError(Throwable e) {
        this.span.recordException(e);
        this.span.setStatus(StatusCode.ERROR);
        this.error = e;
    }
}
