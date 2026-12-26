package io.koraframework.resilient.circuitbreaker;

import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation.CallResult;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerTelemetry;

import java.util.function.LongSupplier;

abstract class AbstractRecordingKoraCircuitBreaker extends AbstractKoraCircuitBreaker {

    AbstractRecordingKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry, LongSupplier currentTimeNanos) {
        super(name, config, failurePredicate, telemetry, currentTimeNanos);
    }

    abstract void recordSuccess();

    abstract void recordIgnored();

    abstract boolean recordFailureAndCheckThreshold();

    @Override
    abstract void clearWindow();

    @Override
    public final void releaseOnSuccess() {
        var observation = this.telemetry.observe();
        try {
            if (!config.enabled()) {
                return;
            }

            if (getState(state.get()) == CircuitBreakerState.CLOSED) {
                recordSuccess();
                observation.recordCallResult(CircuitBreakerState.CLOSED, CallResult.SUCCESS);
                return;
            }

            transitionOnSuccess(observation);
        } finally {
            observation.end();
        }
    }

    @Override
    public final void releaseOnError(Throwable throwable) {
        var observation = this.telemetry.observe();
        try {
            if (!config.enabled()) {
                return;
            }

            if (!failurePredicate.isCircuitBreakerFailure(throwable)) {
                releaseIgnoredError();
                if (getState(state.get()) == CircuitBreakerState.CLOSED) {
                    recordIgnored();
                }
                observation.recordCallResult(getState(state.get()), CallResult.IGNORED_FAILURE);
                return;
            }

            if (getState(state.get()) == CircuitBreakerState.CLOSED) {
                if (recordFailureAndCheckThreshold()) {
                    openFromClosed(observation, throwable);
                } else {
                    observation.observeError(throwable);
                }
                observation.recordCallResult(CircuitBreakerState.CLOSED, CallResult.FAILURE);
                return;
            }

            transitionOnFailure(observation, throwable);
        } finally {
            observation.end();
        }
    }

    private void openFromClosed(CircuitBreakerObservation observation, Throwable throwable) {
        final long currentStateLong = state.get();
        if (getState(currentStateLong) == CircuitBreakerState.CLOSED && state.compareAndSet(currentStateLong, currentElapsedNanos())) {
            clearWindow();
            onStateChange(CircuitBreakerState.CLOSED, CircuitBreakerState.OPEN, throwable, observation);
        } else {
            observation.observeError(throwable);
        }
    }

    static int nextPowerOfTwo(int value) {
        var highest = Integer.highestOneBit(value);
        return highest == value ? value : highest << 1;
    }

    static int stripeIndex(int stripeMask) {
        var x = (int) Thread.currentThread().threadId();
        x ^= x >>> 16;
        x *= 0x7feb352d;
        x ^= x >>> 15;
        return x & stripeMask;
    }
}
