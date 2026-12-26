package io.koraframework.resilient.circuitbreaker.exception;

import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;
import io.koraframework.resilient.exception.ResilientException;

public final class CallNotPermittedException extends ResilientException {

    private final CircuitBreakerState state;

    public CallNotPermittedException(CircuitBreakerState state, String name) {
        super(name, (state == CircuitBreakerState.OPEN)
            ? "Call Is Not Permitted due to CircuitBreaker '" + name + "' been in " + state + " state"
            : "Call Is Not Permitted due to CircuitBreaker '" + name + "' been in " + state + " state and all permitted calls already acquired");
        this.state = state;
    }

    public CircuitBreakerState state() {
        return state;
    }
}
