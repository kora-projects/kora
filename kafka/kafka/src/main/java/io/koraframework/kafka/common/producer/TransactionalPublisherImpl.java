package io.koraframework.kafka.common.producer;

import io.koraframework.application.graph.Lifecycle;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

public final class TransactionalPublisherImpl<P extends GeneratedPublisher> implements TransactionalPublisher<P>, Lifecycle {

    private static final Logger logger = LoggerFactory.getLogger(TransactionalPublisherImpl.class);

    private final BlockingDeque<P> pool = new LinkedBlockingDeque<>();
    private final AtomicBoolean isClosed = new AtomicBoolean(false);
    private final AtomicInteger size = new AtomicInteger(0);
    private final Supplier<? extends P> factory;

    private final KafkaPublisherConfig.TransactionConfig transactionConfig;

    public TransactionalPublisherImpl(KafkaPublisherConfig.TransactionConfig config, Supplier<? extends P> factory) {
        this.transactionConfig = Objects.requireNonNull(config);
        this.factory = factory;
    }

    @Override
    public final Transaction<P> begin() {
        if (this.isClosed.get()) {
            throw new IllegalStateException("Kafka transactional publisher pool is already closed; create transactions only while application component is active");
        }

        var pooledWrapper = this.pool.pollFirst();
        if (pooledWrapper != null) {
            return this.beginTransaction(pooledWrapper);
        }

        if (this.size.incrementAndGet() > this.transactionConfig.maxPoolSize()) {
            this.size.decrementAndGet();
            try {
                var waitedWrapper = this.pool.pollFirst(this.transactionConfig.maxWaitTime().toMillis(), TimeUnit.MILLISECONDS);
                if (waitedWrapper != null) {
                    return this.beginTransaction(waitedWrapper);
                }
                throw new TimeoutException("Pooled producer was not available after " + this.transactionConfig.maxWaitTime());
            } catch (InterruptedException e) {
                throw new KafkaException(e);
            }
        }

        return this.beginTransaction(this.createNewProducer());
    }

    private Transaction<P> beginTransaction(P p) {
        try {
            p.producer().beginTransaction();
        } catch (Throwable e) {
            try {
                this.deleteFromPool(p);
            } catch (Exception ex) {
                e.addSuppressed(ex);
            }
            throw e;
        }
        return new TransactionImpl<>(p, this);
    }

    private P createNewProducer() {
        P p = null;
        try {
            p = this.factory.get();
            p.init();
            p.producer().initTransactions();
            return p;
        } catch (Throwable e) {
            if (p != null) {
                this.releaseInBackground(p);
            } else {
                this.size.decrementAndGet();
            }
            if (e instanceof RuntimeException re) throw re;
            if (e instanceof Error re) throw re;
            throw new IllegalStateException("Kafka transactional publisher failed to create a producer for transaction pool; check producer startup cause", e);
        }
    }

    /**
     * {@link Producer#close()} waits for the requests in flight, up to {@code request.timeout.ms} when the broker does not respond.
     * The caller has already waited {@code max.block.ms} for its transaction, so it does not wait for this as well.
     * The producer keeps its place in the pool until it is closed, so {@code maxPoolSize} limits the producers that are alive.
     */
    private void releaseInBackground(P p) {
        Thread.ofVirtual().name("kafka-publisher-release").start(() -> {
            try {
                p.release();
            } catch (Exception e) {
                logger.warn("Kafka transactional publisher failed to release a producer that did not start", e);
            } finally {
                this.size.decrementAndGet();
            }
        });
    }

    public final void returnToPool(P p) {
        if (this.isClosed.get()) {
            this.releasePublisher(p);
        } else {
            this.pool.addFirst(p);
        }
    }

    public final void deleteFromPool(P p) {
        this.size.decrementAndGet();
        this.releasePublisher(p);
    }

    private void releasePublisher(P p) {
        try {
            p.release();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Kafka transactional publisher failed to release a producer removed from transaction pool", e);
        }
    }

    @Override
    public void init() {
    }

    @Override
    public void release() throws Exception {
        if (this.isClosed.compareAndSet(false, true)) {
            for (var p : this.pool) {
                p.release();
            }
        }
    }
}
