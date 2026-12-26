package io.koraframework.resilient.circuitbreaker;

import io.koraframework.resilient.circuitbreaker.exception.CallNotPermittedException;
import io.koraframework.resilient.circuitbreaker.model.CircuitBreakerState;
import io.koraframework.resilient.circuitbreaker.telemetry.impl.NoopCircuitBreakerTelemetry;
import io.koraframework.resilient.common.ThrowableCallable;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

class RingBufferKoraCircuitBreakerTests extends Assertions {

    private static final Duration WAIT_IN_OPEN = Duration.ofMillis(50);

    @NullMarked
    static class CustomPredicate implements CircuitBreakerPredicate {
@Override
        public boolean isCircuitBreakerFailure(Throwable throwable) {
            return throwable instanceof IllegalStateException;
        }
    }

    private static ConditionFactory awaitily() {
        return Awaitility.await().atMost(Duration.ofSeconds(1)).pollDelay(Duration.ofMillis(5));
    }

    @Test
    void managerCreatesRingBufferCircuitBreakerWhenTypeConfigured() {
        var circuitBreaker = new KoraCircuitBreaker("default", config(4, 2, 50, 2), throwable -> true, NoopCircuitBreakerTelemetry.INSTANCE);

        assertInstanceOf(RingBufferKoraCircuitBreaker.class, circuitBreaker.delegate());
    }

    @Test
    void snapshotSumsOutcomeCounters() {
        var circuitBreaker = new RingBufferKoraCircuitBreaker(
            "default",
            config(4, 1, 100, 1),
            ignoredPredicate(),
            NoopCircuitBreakerTelemetry.INSTANCE
        );

        circuitBreaker.releaseOnSuccess();
        circuitBreaker.releaseOnError(new IllegalStateException());
        var snapshot = circuitBreaker.snapshot();

        assertEquals(1, snapshot.total());
        assertEquals(0, snapshot.failures());
        assertEquals(1, snapshot.ignored());
    }

    @Test
    void switchFromClosedToOpen() {
        var circuitBreaker = ringBuffer(config(10, 8, 30, 3));

        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
        for (int i = 0; i < 7; i++) {
            assertTrue(circuitBreaker.tryAcquire());
            circuitBreaker.releaseOnSuccess();
        }
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());

        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());

        assertFalse(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());
    }

    @Test
    void switchFromClosedToOpenForMinimumNumberOfCalls() {
        var circuitBreaker = ringBuffer(config(2, 2, 100, 1));

        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());

        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());

        assertFalse(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());
    }

    @Test
    void switchFromClosedToOpenToHalfOpenToOpen() {
        var circuitBreaker = ringBuffer(config(2, 2, 100, 2));

        open(circuitBreaker);

        awaitily().until(circuitBreaker::tryAcquire);
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());
        circuitBreaker.releaseOnError(new IllegalStateException());

        assertFalse(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());
    }

    @Test
    void switchFromClosedToOpenToHalfOpenToClosed() {
        var circuitBreaker = ringBuffer(config(2, 2, 100, 2));

        open(circuitBreaker);

        awaitily().until(circuitBreaker::tryAcquire);
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());
        circuitBreaker.releaseOnSuccess();
        assertTrue(circuitBreaker.tryAcquire());
        assertFalse(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnSuccess();

        assertTrue(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
    }

    @Test
    void switchFromClosedToOpenToHalfOpenCorrectlyRestoreIgnoredExceptionToOpen() {
        var circuitBreaker = new RingBufferKoraCircuitBreaker(
            "default",
            config(4, 2, 50, 2),
            new CircuitBreakerPredicate() {
@Override
                public boolean isCircuitBreakerFailure(Throwable throwable) {
                    return !(throwable instanceof UncheckedIOException);
                }
            },
            NoopCircuitBreakerTelemetry.INSTANCE
        );

        open(circuitBreaker);

        awaitily().dontCatchUncaughtExceptions().untilAsserted(() -> assertDoesNotThrow(circuitBreaker::acquire));
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());
        circuitBreaker.releaseOnError(new UncheckedIOException(new IOException("OPS")));
        awaitily().dontCatchUncaughtExceptions().untilAsserted(() -> assertDoesNotThrow(circuitBreaker::acquire));
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());
        circuitBreaker.releaseOnError(new UncheckedIOException(new IOException("OPS")));

        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());
        awaitily().dontCatchUncaughtExceptions().untilAsserted(() -> assertDoesNotThrow(circuitBreaker::acquire));
        circuitBreaker.releaseOnError(new IllegalStateException());

        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());
        assertFalse(circuitBreaker.tryAcquire());
    }

    @Test
    void switchFromClosedToOpenToHalfOpenToOpenToHalfOpenToClosedForAccept() {
        var circuitBreaker = ringBuffer(config(4, 2, 50, 2));
        Callable<Boolean> successCallable = () -> {
            try {
                return circuitBreaker.accept(() -> "success") != null;
            } catch (CallNotPermittedException e) {
                return false;
            }
        };
        ThrowableCallable<Object, RuntimeException> failSupplier = () -> {
            if (true) {
                throw new IllegalStateException();
            }
            return null;
        };

        assertThrows(IllegalStateException.class, () -> circuitBreaker.accept(failSupplier));
        assertThrows(IllegalStateException.class, () -> circuitBreaker.accept(failSupplier));
        assertThrows(CallNotPermittedException.class, () -> circuitBreaker.accept(failSupplier));
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());

        awaitily().until(successCallable);
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());
        assertThrows(IllegalStateException.class, () -> circuitBreaker.accept(failSupplier));
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());

        awaitily().until(successCallable);
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());
        awaitily().until(successCallable);
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
    }

    @Test
    void switchFromClosedToOpenForCustomFailurePredicate() {
        var circuitBreaker = new RingBufferKoraCircuitBreaker(
            "default",
            config(true, 1, 1, 100, 1),
            new CustomPredicate(),
            NoopCircuitBreakerTelemetry.INSTANCE
        );

        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new NullPointerException());
        assertTrue(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
        circuitBreaker.releaseOnError(new IllegalStateException());

        assertFalse(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());
    }

    @Test
    void openToHalfOpenUsesMonotonicTicker() {
        var ticker = new AtomicLong();
        var circuitBreaker = new RingBufferKoraCircuitBreaker(
            "default",
            config(1, 1, 100, 1),
            throwable -> true,
            NoopCircuitBreakerTelemetry.INSTANCE,
            ticker::get
        );

        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());
        assertFalse(circuitBreaker.tryAcquire());

        ticker.addAndGet(WAIT_IN_OPEN.toNanos());

        assertTrue(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());
    }

    @Test
    void disabledCircuitBreakerAlwaysPermitsCalls() {
        var circuitBreaker = ringBuffer(config(false, 1, 1, 100, 1));

        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertTrue(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
        assertThrows(IllegalStateException.class, () -> circuitBreaker.accept(() -> {
            throw new IllegalStateException();
        }));
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
    }

    @Test
    void ringBufferEvictsOldOutcomesExactly() {
        var circuitBreaker = ringBuffer(config(2, 2, 100, 1));

        circuitBreaker.releaseOnError(new IllegalStateException());
        circuitBreaker.releaseOnSuccess();
        circuitBreaker.releaseOnSuccess();
        var snapshot = circuitBreaker.snapshot();

        assertEquals(2, snapshot.total());
        assertEquals(0, snapshot.failures());
    }

    @Test
    void concurrentClosedSuccessRecordingStaysWithinWindow() throws Exception {
        var windowSize = 64;
        var circuitBreaker = ringBuffer(config(windowSize, windowSize, 100, 1));
        var threads = 8;
        var iterations = 2000;
        var start = new CountDownLatch(1);
        var done = new CountDownLatch(threads);
        var failures = new ArrayList<Throwable>();
        var executor = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                executor.execute(() -> {
                    try {
                        start.await();
                        for (int j = 0; j < iterations; j++) {
                            circuitBreaker.releaseOnSuccess();
                        }
                    } catch (Throwable e) {
                        synchronized (failures) {
                            failures.add(e);
                        }
                    } finally {
                        done.countDown();
                    }
                });
            }

            start.countDown();
            assertTrue(done.await(5, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        assertTrue(failures.isEmpty(), () -> failures.toString());
        var snapshot = circuitBreaker.snapshot();
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
        assertEquals(windowSize, snapshot.total());
        assertEquals(0, snapshot.failures());
    }

    @Test
    void ignoredExceptionsInHalfOpenStateShouldNotCorruptStateToOpen() {
        var ticker = new AtomicLong();
        var circuitBreaker = new RingBufferKoraCircuitBreaker(
            "default",
            config(4, 2, 50, 2),
            throwable -> !(throwable instanceof UncheckedIOException),
            NoopCircuitBreakerTelemetry.INSTANCE,
            ticker::get
        );

        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());

        assertFalse(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());

        ticker.addAndGet(WAIT_IN_OPEN.toNanos());
        assertTrue(circuitBreaker.tryAcquire()); // open switched to half open
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());

        // two ignored (predicate-rejected) exceptions must not corrupt the packed half-open state
        circuitBreaker.releaseOnError(new UncheckedIOException(new IOException("ignored 1")));
        circuitBreaker.releaseOnError(new UncheckedIOException(new IOException("ignored 2")));

        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());

        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnSuccess();
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnSuccess();
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
    }

    @Test
    void ignoredExceptionsInHalfOpenStateShouldNotBorrowFromSuccessCounter() {
        var ticker = new AtomicLong();
        var circuitBreaker = new RingBufferKoraCircuitBreaker(
            "default",
            config(4, 2, 50, 2),
            throwable -> !(throwable instanceof UncheckedIOException),
            NoopCircuitBreakerTelemetry.INSTANCE,
            ticker::get
        );
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());

        assertFalse(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());

        ticker.addAndGet(WAIT_IN_OPEN.toNanos());
        assertTrue(circuitBreaker.tryAcquire()); // open switched to half open, acquired=1
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());

        // success is recorded and acquired stays 1, then the first ignored error releases the slot (acquired=0, success=1)
        circuitBreaker.releaseOnSuccess();
        circuitBreaker.releaseOnError(new UncheckedIOException(new IOException("ignored 1")));

        // acquired is already 0: a second ignored error must not borrow from the success counter
        // (without the guard it would turn success=1/acquired=0 into success=0/acquired=0xFFFF and block half-open calls)
        circuitBreaker.releaseOnError(new UncheckedIOException(new IOException("ignored 2")));
        assertEquals(CircuitBreakerState.HALF_OPEN, circuitBreaker.getState());

        // success counter is preserved, so one more successful call closes the breaker (permitted calls = 2)
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnSuccess();
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
    }

    private static void open(RingBufferKoraCircuitBreaker circuitBreaker) {
        assertEquals(CircuitBreakerState.CLOSED, circuitBreaker.getState());
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertTrue(circuitBreaker.tryAcquire());
        circuitBreaker.releaseOnError(new IllegalStateException());
        assertFalse(circuitBreaker.tryAcquire());
        assertEquals(CircuitBreakerState.OPEN, circuitBreaker.getState());
    }

    private static RingBufferKoraCircuitBreaker ringBuffer(CircuitBreakerConfig config) {
        return new RingBufferKoraCircuitBreaker("default", config, throwable -> true, NoopCircuitBreakerTelemetry.INSTANCE);
    }

    private static CircuitBreakerConfig config(int windowSize, int minimumRequiredCalls, int failureRateThreshold, int permittedCallsInHalfOpenState) {
        return config(true, windowSize, minimumRequiredCalls, failureRateThreshold, permittedCallsInHalfOpenState);
    }

    private static CircuitBreakerConfig config(Boolean enabled, int windowSize, int minimumRequiredCalls, int failureRateThreshold, int permittedCallsInHalfOpenState) {
        return new $CircuitBreakerConfig_ConfigValueMapper.CircuitBreakerConfig_Impl(enabled == null || enabled, CircuitBreakerConfig.CircuitBreakerType.RING_BUFFER, countBased(windowSize, null), null, failureRateThreshold, WAIT_IN_OPEN, permittedCallsInHalfOpenState, minimumRequiredCalls, null);
    }

    private static CircuitBreakerPredicate ignoredPredicate() {
        return new CircuitBreakerPredicate() {
@Override
            public boolean isCircuitBreakerFailure(Throwable throwable) {
                return false;
            }
        };
    }

    private static CircuitBreakerConfig.CountBasedConfig countBased(int windowSize, CircuitBreakerConfig.StripedApproxConfig stripedApprox) {
        return new $CircuitBreakerConfig_CountBasedConfig_ConfigValueMapper.CountBasedConfig_Impl(windowSize, stripedApprox);
    }

}



