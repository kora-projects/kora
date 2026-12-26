package io.koraframework.resilient.circuitbreaker;

import io.koraframework.resilient.circuitbreaker.exception.CallNotPermittedException;
import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation.CallAcquireStatus;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerObservation.CallResult;
import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerTelemetry;
import io.koraframework.resilient.common.ThrowableCallable;
import io.koraframework.resilient.common.ThrowableRunnable;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

@SuppressWarnings("ConstantConditions")
abstract class AbstractKoraCircuitBreaker implements CircuitBreaker {

    static final long CLOSED_STATE = 1L << 63;
    private static final long HALF_OPEN_COUNTER_MASK = 0xFFFFL;
    private static final long HALF_OPEN_STATE = 1L << 62;
    private static final long HALF_OPEN_INCREMENT_SUCCESS = 1L << 16;

    final AtomicLong state = new AtomicLong(CLOSED_STATE);
    final String name;
    final CircuitBreakerConfig config;
    final CircuitBreakerPredicate failurePredicate;
    final CircuitBreakerTelemetry telemetry;
    final long waitDurationInOpenStateInNanos;

    private final LongSupplier currentTimeNanos;
    private final long startedNanos;

    AbstractKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry, LongSupplier currentTimeNanos) {
        this.name = name;
        this.config = config;
        this.failurePredicate = failurePredicate;
        this.telemetry = telemetry;
        this.waitDurationInOpenStateInNanos = toNanosSaturated(config.waitDurationInOpenState());
        this.currentTimeNanos = currentTimeNanos;
        this.startedNanos = currentTimeNanos.getAsLong();
    }

    final CircuitBreakerState getState() {
        if (!config.enabled()) {
            return CircuitBreakerState.CLOSED;
        } else {
            return getState(state.get());
        }
    }

    @Override
    public final <E extends Throwable> void accept(ThrowableRunnable<E> runnable) throws E, CallNotPermittedException {
        internalAccept((ThrowableCallable<Object, E>) () -> {
            runnable.run();
            return null;
        }, null);
    }

    @Override
    public final <T, E extends Throwable> T accept(ThrowableCallable<T, E> callable) throws E, CallNotPermittedException {
        return internalAccept(callable, null);
    }

    @Override
    public final <T, E extends Throwable> T accept(ThrowableCallable<T, E> callable, ThrowableCallable<T, E> fallback) throws E, CallNotPermittedException {
        return internalAccept(callable, fallback);
    }

    private <T, E extends Throwable> T internalAccept(ThrowableCallable<T, E> callable, @Nullable ThrowableCallable<T, E> fallback) throws E, CallNotPermittedException {
        if (!config.enabled()) {
            var observation = this.telemetry.observe();
            try {
                observation.recordCallAcquire(CircuitBreakerState.CLOSED, CallAcquireStatus.DISABLED);
                var result = callable.call();
                observation.recordCallResult(CircuitBreakerState.CLOSED, CallResult.SUCCESS);
                return result;
            } catch (Throwable e) {
                observation.observeError(e);
                observation.recordCallResult(CircuitBreakerState.CLOSED, CallResult.FAILURE);
                throw e;
            } finally {
                observation.end();
            }
        }

        try {
            acquire();
            var result = callable.call();
            releaseOnSuccess();
            return result;
        } catch (CallNotPermittedException e) {
            if (fallback == null) {
                throw e;
            }
            recordFallback(e);
        } catch (Throwable e) {
            releaseOnError(e);
            throw e;
        }

        return fallback.call();
    }

    @Override
    public final void acquire() throws CallNotPermittedException {
        if (!tryAcquire()) {
            throw new CallNotPermittedException(getState(state.get()), name);
        }
    }

    @Override
    public final boolean tryAcquire() {
        var observation = this.telemetry.observe();
        try {
            return tryAcquire(observation);
        } catch (Throwable e) {
            observation.observeError(e);
            throw e;
        } finally {
            observation.end();
        }
    }

    private boolean tryAcquire(CircuitBreakerObservation observation) {
        if (!config.enabled()) {
            observation.recordCallAcquire(CircuitBreakerState.CLOSED, CallAcquireStatus.DISABLED);
            return true;
        }

        final long stateLong = state.get();
        final CircuitBreakerState state = getState(stateLong);
        if (state == CircuitBreakerState.CLOSED) {
            observation.recordCallAcquire(state, CallAcquireStatus.PERMITTED);
            return true;
        }

        if (state == CircuitBreakerState.HALF_OPEN) {
            final int acquired = countHalfOpenAcquired(stateLong);
            if (acquired < config.permittedCallsInHalfOpenState()) {
                final boolean isAcquired = this.state.compareAndSet(stateLong, stateLong + 1);
                if (isAcquired) {
                    observation.recordCallAcquire(state, CallAcquireStatus.PERMITTED);
                    return true;
                } else {
                    return tryAcquire(observation);
                }
            } else {
                observation.recordCallAcquire(state, CallAcquireStatus.REJECTED);
                return false;
            }
        }

        final long currentTimeInNanos = currentElapsedNanos();
        final long beenInOpenState = currentTimeInNanos - stateLong;
        // go to half open
        if (beenInOpenState >= waitDurationInOpenStateInNanos) {
            if (this.state.compareAndSet(stateLong, HALF_OPEN_STATE + 1)) {
                clearWindow();
                onStateChange(CircuitBreakerState.OPEN, CircuitBreakerState.HALF_OPEN, null, observation);
                observation.recordCallAcquire(CircuitBreakerState.HALF_OPEN, CallAcquireStatus.PERMITTED);
                return true;
            } else {
                // prob concurrently switched to half open and have to reacquire
                return tryAcquire(observation);
            }
        } else {
            observation.recordCallAcquire(state, CallAcquireStatus.REJECTED);
            return false;
        }
    }

    final void transitionOnSuccess(CircuitBreakerObservation observation) {
        CircuitBreakerState prevState;
        CircuitBreakerState newState;
        while (true) {
            final long currentStateLong = state.get();
            final long newStateLong = calculateStateOnSuccess(currentStateLong);
            if (state.compareAndSet(currentStateLong, newStateLong)) {
                prevState = getState(currentStateLong);
                newState = getState(newStateLong);
                break;
            }
        }

        if (prevState != newState) {
            clearWindow();
            onStateChange(prevState, newState, null, observation);
        }
        observation.recordCallResult(prevState, CallResult.SUCCESS);
    }

    final void transitionOnFailure(CircuitBreakerObservation observation, Throwable throwable) {
        CircuitBreakerState prevState;
        CircuitBreakerState newState;
        while (true) {
            final long currentStateLong = state.get();
            final long newStateLong = calculateStateOnFailure(currentStateLong);
            if (state.compareAndSet(currentStateLong, newStateLong)) {
                prevState = getState(currentStateLong);
                newState = getState(newStateLong);
                break;
            }
        }

        if (prevState != newState) {
            clearWindow();
            onStateChange(prevState, newState, throwable, observation);
        } else {
            observation.observeError(throwable);
        }
        observation.recordCallResult(prevState, CallResult.FAILURE);
    }

    long calculateStateOnSuccess(long currentState) {
        final CircuitBreakerState state = getState(currentState);
        if (state == CircuitBreakerState.HALF_OPEN) {
            final int success = countHalfOpenSuccess(currentState) + 1;
            final int permitted = config.permittedCallsInHalfOpenState();
            if (success >= permitted) {
                return CLOSED_STATE;
            }

            return currentState + HALF_OPEN_INCREMENT_SUCCESS;
        } else {
            return currentState;
        }
    }

    long calculateStateOnFailure(long currentState) {
        final CircuitBreakerState state = getState(currentState);
        if (state == CircuitBreakerState.HALF_OPEN) {
            return currentElapsedNanos();
        } else {
            return currentState;
        }
    }

    final void releaseIgnoredError() {
        while (true) {
            final long currentStateLong = state.get();
            final CircuitBreakerState currentState = getState(currentStateLong);
            if (currentState != CircuitBreakerState.HALF_OPEN) {
                return;
            }
            if (countHalfOpenAcquired(currentStateLong) == 0) {
                return;
            }

            if (state.compareAndSet(currentStateLong, currentStateLong - 1)) {
                return;
            }
        }
    }

    void clearWindow() {}

    final long currentElapsedNanos() {
        return Math.max(0, currentTimeNanos.getAsLong() - startedNanos);
    }

    static void onStateChange(CircuitBreakerState prevState,
                              CircuitBreakerState newState,
                              @Nullable Throwable throwable,
                              CircuitBreakerObservation observation) {
        if (throwable != null) {
            observation.observeError(throwable);
        }
        observation.recordStateChange(prevState, newState);
    }

    private void recordFallback(CallNotPermittedException exception) {
        var observation = this.telemetry.observe();
        try {
            observation.recordCallResult(exception.state(), CallResult.FALLBACK);
        } finally {
            observation.end();
        }
    }

    static CircuitBreakerState getState(long value) {
        return switch ((int) (value >> 62 & 0x03)) {
            case 0 -> CircuitBreakerState.OPEN;
            case 1 -> CircuitBreakerState.HALF_OPEN;
            default -> CircuitBreakerState.CLOSED;
        };
    }

    static int countHalfOpenSuccess(long value) {
        return (int) ((value >> 16) & HALF_OPEN_COUNTER_MASK);
    }

    static int countHalfOpenAcquired(long value) {
        return (int) (value & HALF_OPEN_COUNTER_MASK);
    }

    static long toNanosSaturated(Duration duration) {
        try {
            return duration.toNanos();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }
}
