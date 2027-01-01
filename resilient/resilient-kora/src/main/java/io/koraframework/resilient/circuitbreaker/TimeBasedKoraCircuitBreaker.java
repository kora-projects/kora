package io.koraframework.resilient.circuitbreaker;

import io.koraframework.resilient.circuitbreaker.telemetry.CircuitBreakerTelemetry;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

/**
 * CircuitBreaker - time-based LeapArray implementation.
 * <p>
 * CLOSED-state statistics are stored in a fixed ring of time buckets. The window is time-based, not
 * count-based: it covers the latest configured duration and does not preserve the exact latest N calls.
 * Snapshot is built by summing currently valid buckets and can be briefly eventually consistent around
 * bucket rollover/reset. The state machine and HALF_OPEN counters remain strict and atomic.
 * <p>
 * This implementation is designed for high-RPS hot paths: fixed memory, no per-call allocation, one clock
 * read per CLOSED outcome, and CAS only when a bucket rolls over. {@link CircuitBreakerConfig.TimeBasedCounterType#LONG_ADDER}
 * can reduce contention further, but makes rollover boundaries more approximate than the default striped
 * atomic counters.
 */
@SuppressWarnings("ConstantConditions")
final class TimeBasedKoraCircuitBreaker extends AbstractRecordingKoraCircuitBreaker {

    private static final int OUTCOME_SUCCESS = 1;
    private static final int OUTCOME_FAILURE = 2;
    private static final int OUTCOME_IGNORED = 3;

    private static final long BUCKET_UNINITIALIZED = Long.MIN_VALUE;
    private static final long BUCKET_RESETTING = Long.MIN_VALUE + 1;

    private final long windowDurationNanos;
    private final long bucketLengthNanos;
    private final Bucket[] buckets;
    private final int bucketMask;
    private final boolean bucketCountPowerOfTwo;
    private final int counterStripeMask;

    TimeBasedKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry) {
        this(name, config, failurePredicate, telemetry, System::nanoTime);
    }

    TimeBasedKoraCircuitBreaker(String name, CircuitBreakerConfig config, CircuitBreakerPredicate failurePredicate, CircuitBreakerTelemetry telemetry, LongSupplier currentTimeNanos) {
        super(name, config, failurePredicate, telemetry, currentTimeNanos);
        this.windowDurationNanos = toNanosSaturated(config.timeBased().windowDuration());
        this.bucketLengthNanos = ceilDiv(this.windowDurationNanos, config.timeBased().sampleCount());
        var bucketCount = config.timeBased().sampleCount();
        this.buckets = new Bucket[bucketCount];
        this.bucketMask = bucketCount - 1;
        this.bucketCountPowerOfTwo = Integer.bitCount(bucketCount) == 1;
        var counterStripes = nextPowerOfTwo(config.timeBased().counterStripes());
        this.counterStripeMask = counterStripes - 1;
        var counterType = config.timeBased().counterType() == null
            ? CircuitBreakerConfig.TimeBasedCounterType.ATOMIC
            : config.timeBased().counterType();
        for (int i = 0; i < bucketCount; i++) {
            this.buckets[i] = new Bucket(counterType, counterStripes);
        }
    }

    Snapshot snapshot() {
        return snapshot(currentElapsedNanos());
    }

    @Override
    void recordSuccess() {
        record(OUTCOME_SUCCESS, currentElapsedNanos());
    }

    @Override
    void recordIgnored() {
        record(OUTCOME_IGNORED, currentElapsedNanos());
    }

    @Override
    @Nullable
    Long recordFailureAndGetOpenTime() {
        final long now = currentElapsedNanos();
        record(OUTCOME_FAILURE, now);
        return shouldOpen(now) ? now : null;
    }

    private void record(int outcome, long now) {
        final Bucket bucket = currentBucket(now);
        bucket.counters.increment(outcome, stripeIndex());
    }

    private Bucket currentBucket(long now) {
        final long bucketStart = bucketStart(now);
        final Bucket bucket = this.buckets[bucketIndex(bucketStart)];
        while (true) {
            final long currentStart = bucket.startNanos.get();
            if (currentStart == bucketStart) {
                return bucket;
            }
            if (currentStart == BUCKET_RESETTING) {
                Thread.onSpinWait();
                continue;
            }
            if (currentStart > bucketStart) {
                return bucket;
            }
            if (bucket.startNanos.compareAndSet(currentStart, BUCKET_RESETTING)) {
                bucket.counters.reset();
                bucket.startNanos.set(bucketStart);
                return bucket;
            }
        }
    }

    private boolean shouldOpen(long now) {
        final Snapshot snapshot = snapshot(now);
        if (snapshot.total() < config.minimumRequiredCalls()) {
            return false;
        }

        return snapshot.failures() * 100 / snapshot.total() >= config.failureRateThreshold();
    }

    private Snapshot snapshot(long now) {
        long total = 0;
        long failures = 0;
        long slowCalls = 0;
        long ignored = 0;
        final long minBucketStart = bucketStart(Math.max(0, now - windowDurationNanos));
        for (Bucket bucket : this.buckets) {
            final long bucketStart = bucket.startNanos.get();
            if (bucketStart >= minBucketStart && bucketStart <= now) {
                final Snapshot snapshot = bucket.counters.snapshot();
                total += snapshot.total();
                failures += snapshot.failures();
                slowCalls += snapshot.slowCalls();
                ignored += snapshot.ignored();
            }
        }
        return new Snapshot(total, failures, slowCalls, ignored);
    }

    @Override
    void clearWindow() {
        for (Bucket bucket : this.buckets) {
            bucket.startNanos.set(BUCKET_RESETTING);
            bucket.counters.reset();
            bucket.startNanos.set(BUCKET_UNINITIALIZED);
        }
    }

    private long bucketStart(long now) {
        return now - (now % bucketLengthNanos);
    }

    private int bucketIndex(long bucketStart) {
        var bucketPosition = bucketStart / bucketLengthNanos;
        return this.bucketCountPowerOfTwo
            ? (int) (bucketPosition & bucketMask)
            : (int) (bucketPosition % buckets.length);
    }

    private int stripeIndex() {
        var x = (int) Thread.currentThread().threadId();
        x ^= x >>> 16;
        x *= 0x7feb352d;
        x ^= x >>> 15;
        return x & counterStripeMask;
    }

    private static int nextPowerOfTwo(int value) {
        var highest = Integer.highestOneBit(value);
        return highest == value ? value : highest << 1;
    }

    private static long ceilDiv(long value, long divisor) {
        return value / divisor + (value % divisor == 0 ? 0 : 1);
    }

    record Snapshot(long total, long failures, long slowCalls, long ignored) {}

    private interface BucketCounters {

        void increment(int outcome, int stripe);

        Snapshot snapshot();

        void reset();
    }

    private static final class Bucket {

        private final AtomicLong startNanos = new AtomicLong(BUCKET_UNINITIALIZED);
        private final BucketCounters counters;

        private Bucket(CircuitBreakerConfig.TimeBasedCounterType counterType, int counterStripes) {
            this.counters = switch (counterType) {
                case ATOMIC -> new AtomicCounters(counterStripes);
                case LONG_ADDER -> new LongAdderCounters();
            };
        }
    }

    private static final class AtomicCounters implements BucketCounters {

        private final AtomicLongArray total;
        private final AtomicLongArray failures;
        private final AtomicLongArray slowCalls;
        private final AtomicLongArray ignored;

        private AtomicCounters(int stripes) {
            this.total = new AtomicLongArray(stripes);
            this.failures = new AtomicLongArray(stripes);
            this.slowCalls = new AtomicLongArray(stripes);
            this.ignored = new AtomicLongArray(stripes);
        }

        @Override
        public void increment(int outcome, int stripe) {
            switch (outcome) {
                case OUTCOME_SUCCESS -> total.incrementAndGet(stripe);
                case OUTCOME_FAILURE -> {
                    total.incrementAndGet(stripe);
                    failures.incrementAndGet(stripe);
                }
                case OUTCOME_IGNORED -> ignored.incrementAndGet(stripe);
                default -> {
                }
            }
        }

        @Override
        public Snapshot snapshot() {
            long total = 0;
            long failures = 0;
            long slowCalls = 0;
            long ignored = 0;
            for (int i = 0; i < this.total.length(); i++) {
                total += this.total.get(i);
                failures += this.failures.get(i);
                slowCalls += this.slowCalls.get(i);
                ignored += this.ignored.get(i);
            }
            return new Snapshot(total, failures, slowCalls, ignored);
        }

        @Override
        public void reset() {
            for (int i = 0; i < this.total.length(); i++) {
                total.set(i, 0);
                failures.set(i, 0);
                slowCalls.set(i, 0);
                ignored.set(i, 0);
            }
        }
    }

    private static final class LongAdderCounters implements BucketCounters {

        private final LongAdder total = new LongAdder();
        private final LongAdder failures = new LongAdder();
        private final LongAdder slowCalls = new LongAdder();
        private final LongAdder ignored = new LongAdder();

        @Override
        public void increment(int outcome, int stripe) {
            switch (outcome) {
                case OUTCOME_SUCCESS -> total.increment();
                case OUTCOME_FAILURE -> {
                    total.increment();
                    failures.increment();
                }
                case OUTCOME_IGNORED -> ignored.increment();
                default -> {
                }
            }
        }

        @Override
        public Snapshot snapshot() {
            return new Snapshot(total.sum(), failures.sum(), slowCalls.sum(), ignored.sum());
        }

        @Override
        public void reset() {
            total.reset();
            failures.reset();
            slowCalls.reset();
            ignored.reset();
        }
    }

    @Override
    public String toString() {
        if (!config.enabled()) {
            return "TimeBasedKoraCircuitBreaker{name='" + name + "', enabled=false, state=" + State.CLOSED + '}';
        }
        final long value = state.get();
        final State current = getState(value);
        final StringBuilder sb = new StringBuilder("TimeBasedKoraCircuitBreaker{name='")
            .append(name).append("', state=").append(current);
        switch (current) {
            case CLOSED -> {
                final Snapshot snapshot = snapshot();
                sb.append(", total=").append(snapshot.total())
                    .append(", failures=").append(snapshot.failures())
                    .append(", ignored=").append(snapshot.ignored())
                    .append(", windowDurationNanos=").append(windowDurationNanos);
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
