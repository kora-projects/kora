package io.koraframework.resilient.circuitbreaker;

import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation.CallResult;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerTelemetry;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * CircuitBreaker - Fixed Window implementation
 * <p>
 * Cheapest implementation: one packed {@link AtomicLong} stores CLOSED and HALF_OPEN counters.
 * It has very low memory overhead and a small hot path, but CLOSED statistics are a fixed counter window,
 * not an exact ring of the globally latest N calls.
 * --------------------------------------------------------------------------------------------------
 * Closed {@link #state}
 * 10 | 0000000000000000000000000000000 | 0000000000000000000000000000000
 * ^                     ^                              ^
 * state sign     errors count (31 bits)      request count (31 bits)
 * <p>
 * Open {@link #state}
 * 00 | 00000000000000000000000000000000000000000000000000000000000000
 * ^                                    ^
 * state sign             start time of open state (millis)
 * <p>
 * Half open {@link #state}
 * 01 | 00000000000000 | 0000000000000000 | 0000000000000000 | 0000000000000000
 * ^                           ^                   ^                  ^
 * state sign     error count (16 bit)   success count (16 bits)   acquired count (16 bits)
 * --------------------------------------------------------------------------------------------------
 */
@SuppressWarnings("ConstantConditions")
final class FixedWindowKoraCircuitBreaker extends AbstractKoraCircuitBreaker {

    private static final long CLOSED_COUNTER_MASK = 0x7FFF_FFFFL;

    private static final long COUNTER_INC = 1L;
    private static final long ERR_COUNTER_INC = 1L << 31;
    private static final long BOTH_COUNTERS_INC = ERR_COUNTER_INC + COUNTER_INC;

    FixedWindowKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry) {
        this(name, config, failurePredicate, telemetry, System::nanoTime);
    }

    FixedWindowKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry, LongSupplier currentTimeNanos) {
        super(name, config, failurePredicate, telemetry, currentTimeNanos);
    }

    private int countClosedErrors(long value) {
        return (int) ((value >> 31) & CLOSED_COUNTER_MASK);
    }

    private int countClosedTotal(long value) {
        return (int) (value & CLOSED_COUNTER_MASK);
    }

    private int countHalfOpenError(long value) {
        return (int) ((value >> 32) & HALF_OPEN_COUNTER_MASK);
    }

    @Override
    public void releaseOnSuccess() {
        var observation = this.telemetry.observe();
        try {
            if (!config.enabled()) {
                return;
            }

            transitionOnSuccess(observation);
        } finally {
            observation.end();
        }
    }

    @Override
    long calculateStateOnSuccess(long currentState) {
        if (getState(currentState) != CircuitBreakerState.CLOSED) {
            return super.calculateStateOnSuccess(currentState);
        }

        final int total = countClosedTotal(currentState) + 1;
        if (total == config.countBased().windowSize()) {
            return CLOSED_STATE;
        } else {
            // just increase counter
            return currentState + COUNTER_INC;
        }
    }

    @Override
    public void releaseOnError(Throwable throwable) {
        var observation = this.telemetry.observe();
        try {
            if (!config.enabled()) {
                return;
            }

            if (!failurePredicate.isCircuitBreakerFailure(throwable)) {
                releaseIgnoredError();
                observation.recordCallResult(getState(state.get()), CallResult.IGNORED_FAILURE);
                return;
            }

            transitionOnFailure(observation, throwable);
        } finally {
            observation.end();
        }
    }

    @Override
    long calculateStateOnFailure(long currentState) {
        if (getState(currentState) != CircuitBreakerState.CLOSED) {
            return super.calculateStateOnFailure(currentState);
        }

        final int total = countClosedTotal(currentState) + 1;
        if (total < config.minimumRequiredCalls()) {
            // just increase both counters
            return currentState + BOTH_COUNTERS_INC;
        }

        final float errors = countClosedErrors(currentState) + 1;
        final int failureRatePercentage = (int) (errors / total * 100);
        if (failureRatePercentage >= config.failureRateThreshold()) {
            return currentElapsedNanos();
        } else if (total == config.countBased().windowSize()) {
            return CLOSED_STATE;
        } else {
            // just increase both counters
            return currentState + BOTH_COUNTERS_INC;
        }
    }

    @Override
    public String toString() {
        if (!config.enabled()) {
            return "FixedWindowKoraCircuitBreaker{name='" + name + "', enabled=false, state=" + CircuitBreakerState.CLOSED + '}';
        }
        final long value = state.get();
        final CircuitBreakerState current = getState(value);
        final StringBuilder sb = new StringBuilder("FixedWindowKoraCircuitBreaker{name='")
            .append(name).append("', state=").append(current);
        switch (current) {
            case CLOSED -> sb.append(", errors=").append(countClosedErrors(value))
                .append(", total=").append(countClosedTotal(value))
                .append(", windowSize=").append(config.countBased().windowSize());
            case HALF_OPEN -> sb.append(", success=").append(countHalfOpenSuccess(value))
                .append(", errors=").append(countHalfOpenError(value))
                .append(", acquired=").append(countHalfOpenAcquired(value))
                .append(", permitted=").append(config.permittedCallsInHalfOpenState());
            case OPEN -> sb.append(", openForNanos=").append(Math.max(0, currentElapsedNanos() - value))
                .append(", waitDurationNanos=").append(waitDurationInOpenStateInNanos);
        }
        return sb.append('}').toString();
    }
}
