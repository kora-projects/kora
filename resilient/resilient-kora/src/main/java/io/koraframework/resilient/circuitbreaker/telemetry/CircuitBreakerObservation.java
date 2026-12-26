package io.koraframework.resilient.circuitbreaker.telemetry;

import io.koraframework.common.telemetry.Observation;
import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;

public interface CircuitBreakerObservation extends Observation {

    enum CallAcquireStatus {
        PERMITTED,
        REJECTED,
        DISABLED,
    }

    enum CallResult {
        SUCCESS,
        FAILURE,
        IGNORED_FAILURE,
        FALLBACK
    }

    void recordCallAcquire(CircuitBreakerState state, CallAcquireStatus callStatus);

    void recordCallResult(CircuitBreakerState state, CallResult callResult);

    void recordStateChange(CircuitBreakerState previousState, CircuitBreakerState newState);
}
