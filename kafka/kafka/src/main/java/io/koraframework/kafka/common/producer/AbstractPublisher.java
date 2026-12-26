package io.koraframework.kafka.common.producer;

import io.koraframework.common.util.TimeUtils;
import io.koraframework.kafka.common.producer.telemetry.KafkaPublisherRecordObservation;
import io.koraframework.kafka.common.producer.telemetry.KafkaPublisherTelemetry;
import io.koraframework.kafka.common.producer.telemetry.KafkaPublisherTelemetryConfig;
import io.micrometer.core.instrument.binder.kafka.KafkaClientMetrics;
import org.apache.kafka.clients.producer.Callback;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.helpers.NOPLogger;

import java.util.Properties;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

public abstract class AbstractPublisher implements GeneratedPublisher {

    protected final Logger logger;

    protected final String publisherConfig;
    protected final KafkaPublisherTelemetryConfig telemetryConfig;
    protected final Properties driverProperties;
    protected final KafkaPublisherTelemetry telemetry;

    protected volatile Producer<byte[], byte[]> delegate;
    protected volatile KafkaClientMetrics micrometerMetrics;

    protected AbstractPublisher(String publisherConfig, String publisherImpl, Properties driverProperties, KafkaPublisherTelemetryConfig telemetryConfig, KafkaPublisherTelemetry telemetry) {
        this.publisherConfig = publisherConfig;
        this.telemetryConfig = telemetryConfig;
        this.driverProperties = driverProperties;
        this.telemetry = telemetry;
        var logger = LoggerFactory.getLogger(publisherImpl);
        this.logger = this.telemetryConfig.logging().enabled() && logger.isInfoEnabled()
            ? logger
            : NOPLogger.NOP_LOGGER;
    }

    @Override
    public Producer<byte[], byte[]> producer() {
        return this.delegate;
    }

    @Override
    public KafkaPublisherTelemetry telemetry() {
        return this.telemetry;
    }

    /**
     * Sends the record to the driver and completes the observation exactly once, also when the driver throws instead of reporting the error to the callback.
     *
     * @param record      record to send
     * @param observation observation of this send
     * @param callback    called after the observation is completed
     * @return future returned by the driver
     */
    protected final Future<RecordMetadata> sendObserved(ProducerRecord<byte[], byte[]> record, KafkaPublisherRecordObservation observation, @Nullable Callback callback) {
        var isCompleted = new AtomicBoolean();
        try {
            return this.delegate.send(record, (metadata, exception) -> {
                if (isCompleted.compareAndSet(false, true)) {
                    observation.onCompletion(metadata, exception);
                }
                if (callback != null) {
                    callback.onCompletion(metadata, exception);
                }
            });
        } catch (Throwable e) {
            if (isCompleted.compareAndSet(false, true)) {
                observation.observeError(e);
                observation.end();
            }
            throw e;
        }
    }

    @Override
    public void init() throws Exception {
        if (this.delegate != null) {
            return;
        }
        try {
            logger.atDebug()
                .addKeyValue("publisherName", this.publisherConfig)
                .log("KafkaPublisher starting...");
            final long started = TimeUtils.started();

            var producer = new KafkaProducer<>(driverProperties, new ByteArraySerializer(), new ByteArraySerializer());
            this.delegate = producer;
            if (this.telemetryConfig.metrics().driverMetrics()) {
                this.micrometerMetrics = new KafkaClientMetrics(producer);
                this.micrometerMetrics.bindTo(this.telemetry.meterRegistry());
            }

            logger.atInfo()
                .addKeyValue("publisherName", this.publisherConfig)
                .log("KafkaPublisher started in {}", TimeUtils.tookForLogging(started));
        } catch (Exception e) {
            throw new IllegalStateException("Kafka publisher '%s' failed to start: %s; check publisher config, broker availability, credentials, and TLS/SASL settings".formatted(publisherConfig, e.getMessage()), e);
        }
    }

    @Override
    public void release() throws Exception {
        if (this.delegate == null) {
            return;
        }

        logger.atDebug()
            .addKeyValue("publisherName", this.publisherConfig)
            .log("KafkaPublisher stopping...");
        final long started = TimeUtils.started();

        var delegate = this.delegate;
        var micrometerMetrics = this.micrometerMetrics;
        this.delegate = null;
        this.micrometerMetrics = null;
        try (delegate; micrometerMetrics) {}

        logger.atInfo()
            .addKeyValue("publisherName", this.publisherConfig)
            .log("KafkaPublisher stopped in {}", TimeUtils.tookForLogging(started));
    }
}
