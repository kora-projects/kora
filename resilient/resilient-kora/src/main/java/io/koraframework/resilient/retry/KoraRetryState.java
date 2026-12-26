package io.koraframework.resilient.retry;

import io.koraframework.resilient.retry.telemetry.RetryObservation;
import io.koraframework.resilient.retry.telemetry.RetryObservation.StopReason;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

record KoraRetryState(
    String name,
    KoraRetry retry,
    int attemptsMax,
    RetryPredicate failurePredicate,
    RetryObservation observation,
    AtomicInteger attempts,
    AtomicBoolean terminalFailure,
    AtomicBoolean budgetDenied,
    @Nullable RetryBudget retryBudget
) implements Retry.RetryState {

    @Override
    public int getAttempts() {
        final int usedAttempts = attempts.get();
        return Math.min(usedAttempts, attemptsMax);
    }

    @Override
    public int getAttemptsMax() {
        return attemptsMax;
    }

    @Override
    public long getDelayNanos() {
        return retry.delayNanos(attempts.get());
    }

    @Override
    public RetryStatus onException(Throwable throwable) {
        observation.observeError(throwable);
        if (!failurePredicate.isRetryFailure(throwable)) {
            terminalFailure.set(true);
            return RetryStatus.REJECTED;
        }

        var attemptsUsed = attempts.incrementAndGet();
        if (attemptsUsed <= attemptsMax) {
            if (retryBudget != null && !retryBudget.tryAcquireRetryToken()) {
                terminalFailure.set(true);
                budgetDenied.set(true);
                observation.recordExhausted(StopReason.EXHAUSTED_BUDGET, attemptsUsed - 1);
                return RetryStatus.REJECTED;
            }
            return RetryStatus.ACCEPTED;
        } else {
            terminalFailure.set(true);
            return RetryStatus.EXHAUSTED;
        }
    }

    @Override
    public void doDelay() {
        long nextDelayNanos = getDelayNanos();
        KoraRetry.sleepUninterruptibly(nextDelayNanos);
    }

    @Override
    public void close() {
        var attemptsUsed = attempts.get();
        try {
            if (attemptsUsed > attemptsMax) {
                observation.recordExhausted(StopReason.EXHAUSTED_ATTEMPTS, attemptsMax);
            } else if (attemptsUsed > 0) {
                for (int i = 1; i < attemptsUsed; i++) {
                    final long attemptDelay = retry.computedDelayNanos(i);
                    observation.recordAttempt(attemptDelay);
                }
            }
            if (retryBudget != null && !terminalFailure.get() && !budgetDenied.get()) {
                retryBudget.onSuccess();
            }
        } finally {
            observation.end();
        }
    }

    @Override
    public String toString() {
        return "KoraRetryState{name='" + name + '\''
            + ", attempts=" + attempts.get() + "/" + attemptsMax
            + ", terminalFailure=" + terminalFailure.get()
            + ", budgetDenied=" + budgetDenied.get()
            + ", retryBudget=" + retryBudget
            + '}';
    }
}
