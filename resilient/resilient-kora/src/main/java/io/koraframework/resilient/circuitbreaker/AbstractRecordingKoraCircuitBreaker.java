package io.koraframework.resilient.circuitbreaker;

import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation.CallResult;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerTelemetry;
import org.jspecify.annotations.Nullable;

import java.util.function.LongSupplier;

abstract class AbstractRecordingKoraCircuitBreaker extends AbstractKoraCircuitBreaker {

    AbstractRecordingKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry, LongSupplier currentTimeNanos) {
        super(name, config, failurePredicate, telemetry, currentTimeNanos);
    }

    abstract void recordSuccess();

    abstract void recordIgnored();

    @Nullable
    abstract Long recordFailureAndGetOpenTime();

    @Override
    abstract void clearWindow();

    @Override
    void clearWindowOnHalfOpen() {
        clearWindow();
    }

    @Override
    void transitionOnSuccess(CircuitBreakerObservation observation) {
        if (getState(state.get()) == State.CLOSED) {
            recordSuccess();
            observation.recordCallResult(State.CLOSED, CallResult.SUCCESS);
        } else {
            super.transitionOnSuccess(observation);
        }
    }

    @Override
    void transitionOnFailure(CircuitBreakerObservation observation, Throwable throwable) {
        if (getState(state.get()) != State.CLOSED) {
            super.transitionOnFailure(observation, throwable);
            return;
        }

        final Long openedAtNanos = recordFailureAndGetOpenTime();
        if (openedAtNanos != null) {
            openFromClosed(observation, throwable, openedAtNanos);
        } else {
            observation.observeError(throwable);
        }
        observation.recordCallResult(State.CLOSED, CallResult.FAILURE);
    }

    @Override
    void releaseIgnoredError() {
        super.releaseIgnoredError();
        if (getState(state.get()) == State.CLOSED) {
            recordIgnored();
        }
    }

    private void openFromClosed(CircuitBreakerObservation observation, Throwable throwable, long openedAtNanos) {
        final long currentStateLong = state.get();
        if (getState(currentStateLong) == State.CLOSED && state.compareAndSet(currentStateLong, openedAtNanos)) {
            clearWindow();
            onStateChange(State.CLOSED, State.OPEN, throwable, observation);
        } else {
            observation.observeError(throwable);
        }
    }
}
