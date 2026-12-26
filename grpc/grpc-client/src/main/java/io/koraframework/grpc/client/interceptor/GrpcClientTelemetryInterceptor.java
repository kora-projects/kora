package io.koraframework.grpc.client.interceptor;

import io.grpc.*;
import io.koraframework.grpc.client.telemetry.GrpcClientTelemetry;
import io.koraframework.grpc.client.telemetry.GrpcClientTelemetryCall;
import io.koraframework.grpc.client.telemetry.impl.NoopGrpcClientObservation;
import io.opentelemetry.context.Context;

public final class GrpcClientTelemetryInterceptor implements ClientInterceptor {
    private final GrpcClientTelemetry telemetry;

    public GrpcClientTelemetryInterceptor(GrpcClientTelemetry telemetry) {
        this.telemetry = telemetry;
    }

    @Override
    public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next) {
        var observation = this.telemetry.observe(method, callOptions);
        if (observation == NoopGrpcClientObservation.INSTANCE) {
            return next.newCall(method, callOptions);
        }
        final ClientCall<ReqT, RespT> call;
        try {
            call = next.newCall(method, callOptions);
        } catch (Throwable e) {
            observation.observeError(e);
            observation.end();
            throw e;
        }
        var context = Context.current();
        return new GrpcClientTelemetryCall<>(context, observation, call);
    }
}
