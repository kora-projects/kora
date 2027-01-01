package io.koraframework.kafka.common.producer.telemetry.impl;

import io.koraframework.telemetry.common.MetricTags;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.semconv.incubating.MessagingIncubatingAttributes;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class DefaultKafkaPublisherMetricsFactory {

    public static final DefaultKafkaPublisherMetricsFactory INSTANCE = new DefaultKafkaPublisherMetricsFactory();

    public DefaultKafkaPublisherMetrics create(DefaultKafkaPublisherTelemetry.TelemetryContext context) {
        return new DefaultKafkaPublisherMetrics(context);
    }

    public static class DefaultKafkaPublisherMetrics {

        public record RecordKey(String topic,
                                @Nullable Integer partition,
                                @Nullable Class<? extends Throwable> errorType,
                                @Nullable Tags extraTags) {

            public RecordKey withExtraTags(Tags tags) {
                return new RecordKey(topic, partition, errorType, tags);
            }
        }

        protected final Map<RecordKey, Timer> recordDurationCache = new ConcurrentHashMap<>();
        protected final Map<RecordKey, Counter> sentMessagesCache = new ConcurrentHashMap<>();

        protected final DefaultKafkaPublisherTelemetry.TelemetryContext context;

        public DefaultKafkaPublisherMetrics(DefaultKafkaPublisherTelemetry.TelemetryContext context) {
            this.context = context;
        }

        public void reportHandleRecordTook(String topic,
                                           @Nullable Object recordKey,
                                           Object recordValue,
                                           @Nullable ProducerRecord<byte[], byte[]> record, // when serialization failed
                                           @Nullable RecordMetadata metadata,
                                           @Nullable Throwable error,
                                           long startedRecordHandleInNanos) {
            var took = System.nanoTime() - startedRecordHandleInNanos;

            var key = createMetricRecordKey(topic, recordKey, recordValue, record, metadata, error);
            var durationMeter = this.recordDurationCache.computeIfAbsent(key, _ -> {
                var builder = createMetricRecordDuration(key, topic, recordKey, recordValue, record, metadata, error);
                return builder.register(context.meterRegistry());
            });
            durationMeter.record(took, TimeUnit.NANOSECONDS);

            var counterMeter = this.sentMessagesCache.computeIfAbsent(key, _ -> {
                var builder = createMetricRecordSentCounter(key, topic, recordKey, recordValue, record, metadata, error);
                return builder.register(context.meterRegistry());
            });
            counterMeter.increment();
        }

        protected RecordKey createMetricRecordKey(String topic,
                                                  @Nullable Object key,
                                                  Object value,
                                                  @Nullable ProducerRecord<byte[], byte[]> record,
                                                  @Nullable RecordMetadata metadata,
                                                  @Nullable Throwable error) {
            if (error instanceof CompletionException ce && ce.getCause() != null) {
                error = ce.getCause();
            }
            var errorType = error == null ? null : error.getClass();
            var partition = metadata == null ? null : metadata.partition();
            return new RecordKey(topic, partition, errorType, null);
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Timer.Builder createMetricRecordDuration(RecordKey metricKey,
                                                           String topic,
                                                           @Nullable Object key,
                                                           Object value,
                                                           @Nullable ProducerRecord<byte[], byte[]> record, // when serialization failed
                                                           @Nullable RecordMetadata metadata,
                                                           @Nullable Throwable error) {
            return Timer.builder("messaging.client.operation.duration")
                .serviceLevelObjectives(context.config().metrics().slo())
                .tags(createTags(metricKey));
        }

        // DO NOT ADD DYNAMIC TAGS IN BUILDER, use metric key instead of metric collision will happen
        protected Counter.Builder createMetricRecordSentCounter(RecordKey metricKey,
                                                                String topic,
                                                                @Nullable Object key,
                                                                Object value,
                                                                @Nullable ProducerRecord<byte[], byte[]> record, // when serialization failed
                                                                @Nullable RecordMetadata metadata,
                                                                @Nullable Throwable error) {
            return Counter.builder("messaging.client.sent.messages")
                .tags(createTags(metricKey));
        }

        private Tags createTags(RecordKey metricKey) {
            var partition = metricKey.partition() == null ? "" : String.valueOf(metricKey.partition());

            return Tags.of(
                    MessagingIncubatingAttributes.MESSAGING_SYSTEM.getKey(), MessagingIncubatingAttributes.MessagingSystemIncubatingValues.KAFKA,
                    MessagingIncubatingAttributes.MESSAGING_CLIENT_ID.getKey(), context.clientId(),
                    MessagingIncubatingAttributes.MESSAGING_OPERATION_NAME.getKey(), "send",
                    MessagingIncubatingAttributes.MESSAGING_OPERATION_TYPE.getKey(), MessagingIncubatingAttributes.MessagingOperationTypeIncubatingValues.SEND,
                    DefaultKafkaPublisherTelemetry.SYSTEM_CONFIG_PATH, context.publisherConfig(),
                    DefaultKafkaPublisherTelemetry.SYSTEM_NAME_SIMPLE, context.publisherSimpleName(),
                    DefaultKafkaPublisherTelemetry.SYSTEM_NAME_CANONICAL, context.publisherCanonicalName())
                .and(MetricTags.configured(context.config().metrics()))
                .and(MetricTags.errorType(metricKey.errorType()))
                .and(
                    MessagingIncubatingAttributes.MESSAGING_DESTINATION_NAME.getKey(), metricKey.topic(),
                    MessagingIncubatingAttributes.MESSAGING_DESTINATION_PARTITION_ID.getKey(), partition)
                .and(metricKey.extraTags());
        }
    }
}
