package io.koraframework.resilient.circuitbreaker.telemetry.impl;

import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;
import io.koraframework.resilient.circuitbreaker.telemetry.*;
import io.opentelemetry.api.trace.Span;
import org.jspecify.annotations.Nullable;

public class DefaultCircuitBreakerObservation implements CircuitBreakerObservation {

    protected final DefaultCircuitBreakerTelemetry.TelemetryContext context;
    protected final DefaultCircuitBreakerLoggerFactory.DefaultCircuitBreakerLogger logger;
    protected final DefaultCircuitBreakerMetricsFactory.DefaultCircuitBreakerMetrics metrics;
    protected final long startNanos = System.nanoTime();

    protected @Nullable CircuitBreakerState state;
    protected CircuitBreakerObservation.@Nullable CallAcquireStatus callStatus;
    protected @Nullable CircuitBreakerState resultState;
    protected CircuitBreakerObservation.@Nullable CallResult callResult;
    protected @Nullable CircuitBreakerState newState;
    @Nullable
    protected Throwable exception;

    public DefaultCircuitBreakerObservation(DefaultCircuitBreakerTelemetry.TelemetryContext context,
                                            DefaultCircuitBreakerLoggerFactory.DefaultCircuitBreakerLogger logger,
                                            DefaultCircuitBreakerMetricsFactory.DefaultCircuitBreakerMetrics metrics) {
        this.context = context;
        this.logger = logger;
        this.metrics = metrics;
        logger.logStartAcquire();
    }

    @Override
    public void recordCallAcquire(CircuitBreakerState state, CircuitBreakerObservation.CallAcquireStatus callStatus) {
        this.state = state;
        this.callStatus = callStatus;
    }

    @Override
    public void recordCallResult(CircuitBreakerState state, CircuitBreakerObservation.CallResult callResult) {
        this.resultState = state;
        this.callResult = callResult;
    }

    @Override
    public void recordStateChange(CircuitBreakerState previousState, CircuitBreakerState newState) {
        this.newState = newState;
        this.logger.logStateChange(previousState, newState);
    }

    @Override
    public void observeError(Throwable e) {
        this.exception = e;
    }

    @Override
    public Span span() {
        return Span.getInvalid();
    }

    @Override
    public void end() {
        if (this.newState != null) {
            this.metrics.recordState(this.newState);
        }
        if (this.state != null && this.callStatus != null) {
            this.metrics.recordCallAcquire(this.state, this.callStatus);
            this.logger.logAcquire(this.state, this.callStatus, System.nanoTime() - this.startNanos, this.exception);
        }
        if (this.resultState != null && this.callResult != null) {
            this.metrics.recordCallResult(this.resultState, this.callResult);
            this.logger.logResult(this.resultState, this.callResult, System.nanoTime() - this.startNanos, this.exception);
        }
    }
}
