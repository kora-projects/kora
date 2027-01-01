package io.koraframework.resilient.circuitbreaker;

import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerTelemetry;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * CircuitBreaker - striped approximate count window implementation.
 * <p>
 * CLOSED-state statistics are intentionally approximate: every stripe owns a local ring and local counters,
 * and global snapshot is the sum of stripe snapshots. Under uneven thread distribution the effective global
 * window can be shifted and does not represent a strict FIFO of last N calls. The state machine remains strict
 * and atomic.
 * <p>
 * This is the fastest hot-path implementation for high concurrency: writes avoid a global sequencer and
 * update only one stripe. The trade-off is approximate statistics instead of exact global count-based order.
 */
@SuppressWarnings("ConstantConditions")
final class StripedApproxKoraCircuitBreaker extends AbstractRecordingKoraCircuitBreaker {

    private static final long HALF_OPEN_INCREMENT_ERROR = 1L << 32;

    private static final int OUTCOME_EMPTY = 0;
    private static final int OUTCOME_SUCCESS = 1;
    private static final int OUTCOME_FAILURE = 2;
    private static final int OUTCOME_IGNORED = 3;
    private static final int OUTCOME_SLOW = 4;

    private static final int COUNTER_BITS = 16;
    private static final long COUNTER_MASK = 0xFFFFL;
    private static final int FAILURE_SHIFT = 16;
    private static final int SLOW_SHIFT = 32;
    private static final int IGNORED_SHIFT = 48;

    private final Stripe[] stripes;
    private final int stripeMask;

    StripedApproxKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry) {
        this(name, config, failurePredicate, telemetry, System::nanoTime);
    }

    StripedApproxKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry, LongSupplier currentTimeNanos) {
        super(name, config, failurePredicate, telemetry, currentTimeNanos);

        var stripedApprox = config.countBased().stripedApprox();
        var configuredStripes = stripedApprox == null
            ? CircuitBreakerConfig.StripedApproxConfig.STRIPED_APPROX_DEFAULT_STRIPES
            : stripedApprox.stripes();
        var stripeCount = Math.min(configuredStripes, Math.toIntExact(config.countBased().windowSize()));
        stripeCount = nextPowerOfTwo(stripeCount);
        this.stripes = new Stripe[stripeCount];
        this.stripeMask = stripeCount - 1;
        var stripeWindowSize = Math.toIntExact((config.countBased().windowSize() + stripeCount - 1) / stripeCount);
        for (int i = 0; i < stripeCount; i++) {
            this.stripes[i] = new Stripe(stripeWindowSize);
        }
    }

    Snapshot snapshot() {
        long total = 0;
        long failures = 0;
        long slowCalls = 0;
        long ignored = 0;
        for (Stripe localStripe : this.stripes) {
            var counters = localStripe.counters.get();
            total += total(counters);
            failures += failures(counters);
            slowCalls += slowCalls(counters);
            ignored += ignored(counters);
        }
        return new Snapshot(total, failures, slowCalls, ignored);
    }

    @Override
    void recordSuccess() {
        stripe().record(OUTCOME_SUCCESS);
    }

    @Override
    void recordIgnored() {
        stripe().record(OUTCOME_IGNORED);
    }

    @Override
    @Nullable
    Long recordFailureAndGetOpenTime() {
        stripe().record(OUTCOME_FAILURE);
        return shouldOpen() ? currentElapsedNanos() : null;
    }

    @Override
    void clearWindowOnHalfOpen() {}

    private boolean shouldOpen() {
        long total = 0;
        long failures = 0;
        for (Stripe localStripe : this.stripes) {
            var counters = localStripe.counters.get();
            total += total(counters);
            failures += failures(counters);
        }
        if (total < config.minimumRequiredCalls()) {
            return false;
        }

        return (int) (failures * 100 / total) >= config.failureRateThreshold();
    }

    @Override
    void clearWindow() {
        for (Stripe localStripe : this.stripes) {
            localStripe.clear();
        }
    }

    private Stripe stripe() {
        return this.stripes[stripeIndex()];
    }

    private int stripeIndex() {
        var x = (int) Thread.currentThread().threadId();
        x ^= x >>> 16;
        x *= 0x7feb352d;
        x ^= x >>> 15;
        return x & stripeMask;
    }

    private static long packedDelta(int outcome) {
        return switch (outcome) {
            case OUTCOME_SUCCESS -> 1L;
            case OUTCOME_FAILURE -> 1L | (1L << FAILURE_SHIFT);
            case OUTCOME_IGNORED -> 1L << IGNORED_SHIFT;
            case OUTCOME_SLOW -> 1L | (1L << SLOW_SHIFT);
            default -> 0L;
        };
    }

    private static long total(long counters) {
        return counters & COUNTER_MASK;
    }

    private static long failures(long counters) {
        return (counters >>> FAILURE_SHIFT) & COUNTER_MASK;
    }

    private static long slowCalls(long counters) {
        return (counters >>> SLOW_SHIFT) & COUNTER_MASK;
    }

    private static long ignored(long counters) {
        return (counters >>> IGNORED_SHIFT) & COUNTER_MASK;
    }

    private static int nextPowerOfTwo(int value) {
        var highest = Integer.highestOneBit(value);
        return highest == value ? value : highest << 1;
    }

    record Snapshot(long total, long failures, long slowCalls, long ignored) {}

    private static final class Stripe {

        private final AtomicInteger cursor = new AtomicInteger();
        private final AtomicIntegerArray outcomes;
        private final AtomicLong counters = new AtomicLong();

        private Stripe(int windowSize) {
            this.outcomes = new AtomicIntegerArray(windowSize);
        }

        private void record(int outcome) {
            var position = cursor.getAndIncrement();
            var slot = (position & Integer.MAX_VALUE) % outcomes.length();
            var previous = outcomes.getAndSet(slot, outcome);
            counters.addAndGet(packedDelta(outcome) - packedDelta(previous));
        }

        private void clear() {
            for (int i = 0; i < outcomes.length(); i++) {
                outcomes.set(i, OUTCOME_EMPTY);
            }
            counters.set(0);
            cursor.set(0);
        }
    }

    @Override
    public String toString() {
        if (!config.enabled()) {
            return "StripedApproxKoraCircuitBreaker{name='" + name + "', enabled=false, state=" + State.CLOSED + '}';
        }
        final long value = state.get();
        final State current = getState(value);
        final StringBuilder sb = new StringBuilder("StripedApproxKoraCircuitBreaker{name='")
            .append(name).append("', state=").append(current);
        switch (current) {
            case CLOSED -> {
                final Snapshot snapshot = snapshot();
                sb.append(", total=").append(snapshot.total())
                    .append(", failures=").append(snapshot.failures())
                    .append(", ignored=").append(snapshot.ignored())
                    .append(", windowSize=").append(config.countBased().windowSize())
                    .append(", stripes=").append(stripes.length);
            }
            case HALF_OPEN -> sb.append(", success=").append(countHalfOpenSuccess(value))
                .append(", acquired=").append(countHalfOpenAcquired(value))
                .append(", permitted=").append(config.permittedCallsInHalfOpenState());
            case OPEN -> sb.append(", openForNanos=").append(Math.max(0, currentElapsedNanos() - value))
                .append(", waitDurationNanos=").append(waitDurationInOpenStateInNanos);
        }
        return sb.append('}').toString();
    }
}
