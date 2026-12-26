package io.koraframework.resilient.circuitbreaker.telemetry.impl;

import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;
import io.koraframework.resilient.circuitbreaker.telemetry.*;
import io.opentelemetry.api.trace.Span;

public final class NoopCircuitBreakerObservation implements CircuitBreakerObservation {

    public static final NoopCircuitBreakerObservation INSTANCE = new NoopCircuitBreakerObservation();

    private NoopCircuitBreakerObservation() {}

    @Override
    public void recordCallAcquire(CircuitBreakerState state, CallAcquireStatus callStatus) {}

    @Override
    public void recordCallResult(CircuitBreakerState state, CallResult callResult) {}

    @Override
    public void recordStateChange(CircuitBreakerState previousState, CircuitBreakerState newState) {}

    @Override
    public Span span() {
        return Span.getInvalid();
    }

    @Override
    public void end() {}

    @Override
    public void observeError(Throwable e) {}
}
