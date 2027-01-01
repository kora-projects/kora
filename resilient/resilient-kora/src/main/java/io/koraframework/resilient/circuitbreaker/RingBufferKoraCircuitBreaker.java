package io.koraframework.resilient.circuitbreaker;

import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerTelemetry;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.LongSupplier;

/**
 * CircuitBreaker - exact count-based sequenced ring buffer implementation.
 * <p>
 * CLOSED-state statistics use one global completion sequence and per-slot CAS. This preserves a global
 * order for completed calls without locks, synchronized blocks, or a global CAS loop around the whole ring.
 * Counters are maintained incrementally and can be briefly eventually consistent while a completion owns a
 * sequence but has not yet published its slot. The state machine itself remains strict and atomic.
 * <p>
 * This is the strongest count-based implementation: the CLOSED window tracks the globally latest N completion
 * events by sequence. It is more precise than {@link StripedApproxKoraCircuitBreaker}, but the global sequencer
 * and slot CAS make the hot path more expensive under very high contention.
 */
@SuppressWarnings("ConstantConditions")
final class RingBufferKoraCircuitBreaker extends AbstractRecordingKoraCircuitBreaker {

    private static final int OUTCOME_EMPTY = 0;
    private static final int OUTCOME_SUCCESS = 1;
    private static final int OUTCOME_FAILURE = 2;
    private static final int OUTCOME_IGNORED = 8;

    private static final long OUTCOME_MASK = 0xFFL;
    private static final long SEQUENCE_MASK = 0xFFFF_FFFFFFL;
    private static final int SEQUENCE_SHIFT = 8;
    private static final int EPOCH_SHIFT = 48;

    private final AtomicLong sequence = new AtomicLong();
    private final AtomicLong windowEpoch = new AtomicLong(2);
    private final AtomicLongArray ringSlots;
    private final int windowSize;
    private final AtomicInteger bufferedCalls = new AtomicInteger();
    private final AtomicInteger failedCalls = new AtomicInteger();
    private final AtomicInteger slowCalls = new AtomicInteger();
    private final AtomicInteger ignoredCalls = new AtomicInteger();

    RingBufferKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry) {
        this(name, config, failurePredicate, telemetry, System::nanoTime);
    }

    RingBufferKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry, LongSupplier currentTimeNanos) {
        super(name, config, failurePredicate, telemetry, currentTimeNanos);
        this.windowSize = Math.toIntExact(config.countBased().windowSize());
        this.ringSlots = new AtomicLongArray(this.windowSize);
    }

    Snapshot snapshot() {
        return new Snapshot(
            bufferedCalls.get(),
            failedCalls.get(),
            slowCalls.get(),
            ignoredCalls.get()
        );
    }

    @Override
    void recordSuccess() {
        record(OUTCOME_SUCCESS);
    }

    @Override
    void recordIgnored() {
        record(OUTCOME_IGNORED);
    }

    @Override
    @Nullable
    Long recordFailureAndGetOpenTime() {
        record(OUTCOME_FAILURE);
        return shouldOpen() ? currentElapsedNanos() : null;
    }

    private boolean record(int outcome) {
        final long fullEpoch = stableEpoch();
        final long slotEpoch = slotEpoch(fullEpoch);
        final long seq = sequence.getAndIncrement() & SEQUENCE_MASK;
        final int slot = (int) (seq % windowSize);
        final long newPacked = pack(slotEpoch, seq, outcome);

        while (windowEpoch.get() == fullEpoch) {
            final long oldPacked = ringSlots.get(slot);
            final long oldEpoch = epoch(oldPacked);
            if (oldEpoch == slotEpoch && sequence(oldPacked) >= seq) {
                return false;
            }

            if (ringSlots.compareAndSet(slot, oldPacked, newPacked)) {
                if (windowEpoch.get() != fullEpoch) {
                    ringSlots.compareAndSet(slot, newPacked, 0);
                    return false;
                }

                final int oldOutcome = oldEpoch == slotEpoch ? outcome(oldPacked) : OUTCOME_EMPTY;
                applyDelta(oldOutcome, outcome);
                return true;
            }
        }

        return false;
    }

    private long stableEpoch() {
        while (true) {
            final long epoch = windowEpoch.get();
            if ((epoch & 1L) == 0) {
                return epoch;
            }
            Thread.onSpinWait();
        }
    }

    private void applyDelta(int oldOutcome, int newOutcome) {
        final int totalDelta = totalDelta(newOutcome) - totalDelta(oldOutcome);
        if (totalDelta != 0) {
            bufferedCalls.addAndGet(totalDelta);
        }

        final int failureDelta = failureDelta(newOutcome) - failureDelta(oldOutcome);
        if (failureDelta != 0) {
            failedCalls.addAndGet(failureDelta);
        }

        final int slowDelta = slowDelta(newOutcome) - slowDelta(oldOutcome);
        if (slowDelta != 0) {
            slowCalls.addAndGet(slowDelta);
        }

        final int ignoredDelta = ignoredDelta(newOutcome) - ignoredDelta(oldOutcome);
        if (ignoredDelta != 0) {
            ignoredCalls.addAndGet(ignoredDelta);
        }
    }

    private boolean shouldOpen() {
        final int total = bufferedCalls.get();
        if (total < config.minimumRequiredCalls()) {
            return false;
        }

        return failedCalls.get() * 100 / total >= config.failureRateThreshold();
    }

    @Override
    void clearWindow() {
        windowEpoch.incrementAndGet();
        for (int i = 0; i < ringSlots.length(); i++) {
            ringSlots.set(i, 0);
        }
        sequence.set(0);
        bufferedCalls.set(0);
        failedCalls.set(0);
        slowCalls.set(0);
        ignoredCalls.set(0);
        windowEpoch.incrementAndGet();
    }

    private static long pack(long epoch, long sequence, int outcome) {
        return (epoch << EPOCH_SHIFT) | ((sequence & SEQUENCE_MASK) << SEQUENCE_SHIFT) | (outcome & OUTCOME_MASK);
    }

    private static long slotEpoch(long epoch) {
        return epoch & 0xFFFFL;
    }

    private static long epoch(long packed) {
        return packed >>> EPOCH_SHIFT;
    }

    private static long sequence(long packed) {
        return (packed >>> SEQUENCE_SHIFT) & SEQUENCE_MASK;
    }

    private static int outcome(long packed) {
        return (int) (packed & OUTCOME_MASK);
    }

    private static int totalDelta(int outcome) {
        return switch (outcome) {
            case OUTCOME_SUCCESS, OUTCOME_FAILURE -> 1;
            default -> 0;
        };
    }

    private static int failureDelta(int outcome) {
        return outcome == OUTCOME_FAILURE ? 1 : 0;
    }

    private static int slowDelta(int outcome) {
        return 0;
    }

    private static int ignoredDelta(int outcome) {
        return outcome == OUTCOME_IGNORED ? 1 : 0;
    }

    record Snapshot(int total, int failures, int slowCalls, int ignored) {}

    @Override
    public String toString() {
        if (!config.enabled()) {
            return "RingBufferKoraCircuitBreaker{name='" + name + "', enabled=false, state=" + State.CLOSED + '}';
        }
        final long value = state.get();
        final State current = getState(value);
        final StringBuilder sb = new StringBuilder("RingBufferKoraCircuitBreaker{name='")
            .append(name).append("', state=").append(current);
        switch (current) {
            case CLOSED -> {
                final Snapshot snapshot = snapshot();
                sb.append(", total=").append(snapshot.total())
                    .append(", failures=").append(snapshot.failures())
                    .append(", ignored=").append(snapshot.ignored())
                    .append(", windowSize=").append(windowSize);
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
