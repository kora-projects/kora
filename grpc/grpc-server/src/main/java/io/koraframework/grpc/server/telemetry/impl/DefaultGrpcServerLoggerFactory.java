package io.koraframework.grpc.server.telemetry.impl;

import io.grpc.Metadata;
import io.grpc.Status;
import io.koraframework.grpc.common.telemetry.MaskingUtils;
import io.koraframework.logging.common.arg.StructuredArgument;
import io.koraframework.logging.common.masking.MaskingStrategy;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JsonGenerator;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public class DefaultGrpcServerLoggerFactory {

    public static final DefaultGrpcServerLoggerFactory INSTANCE = new DefaultGrpcServerLoggerFactory(value -> "***");

    private final MaskingStrategy maskingStrategy;

    public DefaultGrpcServerLoggerFactory() {
        this(value -> "***");
    }

    public DefaultGrpcServerLoggerFactory(MaskingStrategy maskingStrategy) {
        this.maskingStrategy = maskingStrategy;
    }

    public DefaultGrpcServerLogger create(DefaultGrpcServerTelemetry.TelemetryContext context) {
        var requestLog = LoggerFactory.getLogger("io.koraframework.grpc.server.GrpcServer.request");
        var responseLog = LoggerFactory.getLogger("io.koraframework.grpc.server.GrpcServer.response");
        return new DefaultGrpcServerLogger(context, requestLog, responseLog, this.maskingStrategy);
    }

    public static class DefaultGrpcServerLogger {

        protected final DefaultGrpcServerTelemetry.TelemetryContext context;
        protected final Logger requestLog;
        protected final Logger responseLog;
        protected final MaskingStrategy maskingStrategy;
        protected final Set<String> maskedHeaders;

        public DefaultGrpcServerLogger(DefaultGrpcServerTelemetry.TelemetryContext context, Logger requestLog, Logger responseLog) {
            this(context, requestLog, responseLog, value -> "***");
        }

        public DefaultGrpcServerLogger(DefaultGrpcServerTelemetry.TelemetryContext context,
                                       Logger requestLog,
                                       Logger responseLog,
                                       MaskingStrategy maskingStrategy) {
            this.context = context;
            this.requestLog = requestLog;
            this.responseLog = responseLog;
            this.maskingStrategy = maskingStrategy;
            this.maskedHeaders = context.config().logging().maskHeaders().stream()
                .map(key -> key.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        }

        public boolean logRequestBody() {
            return this.requestLog.isTraceEnabled();
        }

        public boolean logResponseBody() {
            return this.responseLog.isTraceEnabled();
        }

        public void logRequest(String service, String method, Metadata requestHeaders, @Nullable Object requestMessage) {
            if (!this.requestLog.isInfoEnabled()) {
                return;
            }
            var headers = this.requestLog.isDebugEnabled() ? MaskingUtils.toMaskedString(this.maskedHeaders, this.maskingStrategy, requestHeaders) : null;
            var body = this.requestLog.isTraceEnabled()
                ? this.context.bodyConverter().convertRequestMessage(service, method, requestHeaders, requestMessage)
                : null;
            this.requestLog.atInfo()
                .addKeyValue("grpcRequest", StructuredArgument.value(gen -> {
                    gen.writeStartObject();
                    this.writeCall(gen, service, method);
                    if (headers != null) {
                        gen.writeStringProperty("headers", headers);
                    }
                    if (body != null) {
                        gen.writeStringProperty("body", body);
                    }
                    gen.writeEndObject();
                }))
                .log("GrpcCall received");
        }

        public void logResponse(String service,
                                String method,
                                @Nullable Status status,
                                @Nullable Throwable error,
                                @Nullable Object responseMessage,
                                long processingTimeNanos) {
            if (error == null && !this.responseLog.isInfoEnabled()) {
                return;
            }
            if (error != null && !this.responseLog.isWarnEnabled()) {
                return;
            }
            var statusCode = status == null ? Status.Code.UNKNOWN : status.getCode();
            var exceptionType = error == null ? null : error.getClass().getCanonicalName();
            var body = this.responseLog.isTraceEnabled() && responseMessage != null
                ? this.context.bodyConverter().convertResponseMessage(responseMessage)
                : null;
            var arg = StructuredArgument.value(gen -> {
                gen.writeStartObject();
                this.writeCall(gen, service, method);
                gen.writeNumberProperty("processingTime", processingTimeNanos / 1_000_000);
                gen.writeStringProperty("status", statusCode.name());
                if (exceptionType != null) {
                    gen.writeStringProperty("exceptionType", exceptionType);
                }
                if (body != null) {
                    gen.writeStringProperty("body", body);
                }
                gen.writeEndObject();
            });
            if (error == null) {
                this.responseLog.atInfo()
                    .addKeyValue("grpcResponse", arg)
                    .log("GrpcCall responded");
            } else {
                this.responseLog.atWarn()
                    .addKeyValue("grpcResponse", arg)
                    .setCause(error)
                    .log("GrpcCall responded");
            }
        }

        private void writeCall(JsonGenerator gen, String service, String method) {
            gen.writeStringProperty("serverName", this.context.name());
            gen.writeNumberProperty("serverPort", this.context.port());
            gen.writeStringProperty("serviceName", service);
            gen.writeStringProperty("operation", service + "/" + method);
        }
    }
}
