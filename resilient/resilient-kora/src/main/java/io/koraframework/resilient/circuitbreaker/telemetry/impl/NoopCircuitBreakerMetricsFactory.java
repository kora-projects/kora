package io.koraframework.resilient.circuitbreaker.telemetry.impl;

import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation;

public final class NoopCircuitBreakerMetricsFactory extends DefaultCircuitBreakerMetricsFactory {

    public static final NoopCircuitBreakerMetricsFactory INSTANCE = new NoopCircuitBreakerMetricsFactory();

    private NoopCircuitBreakerMetricsFactory() {}

    @Override
    public DefaultCircuitBreakerMetrics create(DefaultCircuitBreakerTelemetry.TelemetryContext context) {
        return NoopCircuitBreakerMetrics.INSTANCE;
    }

    public static final class NoopCircuitBreakerMetrics extends DefaultCircuitBreakerMetrics {

        public static final NoopCircuitBreakerMetrics INSTANCE = new NoopCircuitBreakerMetrics();

        private NoopCircuitBreakerMetrics() {
            super(DefaultCircuitBreakerTelemetry.TelemetryContext.EMPTY);
        }

        @Override
        public void recordCallAcquire(CircuitBreakerState state, CircuitBreakerObservation.CallAcquireStatus callStatus) {}

        @Override
        public void recordCallResult(CircuitBreakerState state, CircuitBreakerObservation.CallResult callResult) {}

        @Override
        public void recordState(CircuitBreakerState newState) {}
    }
}
