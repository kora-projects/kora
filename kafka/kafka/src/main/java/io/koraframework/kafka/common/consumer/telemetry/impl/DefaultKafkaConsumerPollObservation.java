package io.koraframework.kafka.common.consumer.telemetry.impl;

import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerPollObservation;
import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerRecordObservation;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.semconv.ErrorAttributes;
import io.opentelemetry.semconv.incubating.MessagingIncubatingAttributes;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;

import static io.koraframework.kafka.common.consumer.telemetry.impl.DefaultKafkaConsumerTelemetry.SYSTEM_CONFIG_PATH;
import static io.koraframework.kafka.common.consumer.telemetry.impl.DefaultKafkaConsumerTelemetry.SYSTEM_NAME_CANONICAL;
import static io.koraframework.kafka.common.consumer.telemetry.impl.DefaultKafkaConsumerTelemetry.SYSTEM_NAME_SIMPLE;

public class DefaultKafkaConsumerPollObservation implements KafkaConsumerPollObservation {

    protected final DefaultKafkaConsumerTelemetry.TelemetryContext context;
    protected final DefaultKafkaConsumerLoggerFactory.DefaultKafkaConsumerLogger logger;
    protected final DefaultKafkaConsumerMetricsFactory.DefaultKafkaConsumerMetrics metrics;
    protected final Span span;

    private ConsumerRecords<?, ?> records;
    private long startedRecordsHandle;
    @Nullable
    private Throwable error;
    private boolean ended;

    public DefaultKafkaConsumerPollObservation(DefaultKafkaConsumerTelemetry.TelemetryContext context,
                                               DefaultKafkaConsumerLoggerFactory.DefaultKafkaConsumerLogger logger,
                                               DefaultKafkaConsumerMetricsFactory.DefaultKafkaConsumerMetrics metrics,
                                               Span span) {
        this.context = context;
        this.logger = logger;
        this.metrics = metrics;
        this.span = span;
    }

    @Override
    public void observeRecords(ConsumerRecords<?, ?> records) {
        this.startedRecordsHandle = System.nanoTime();
        this.records = records;
        this.span.setAttribute(MessagingIncubatingAttributes.MESSAGING_BATCH_MESSAGE_COUNT, (long) records.count());

        logger.logRecordsReceived(records);
    }

    @Override
    public Span span() {
        return this.span;
    }

    /**
     * Both the records handler and the consumer container end the observation of a failed batch, the batch is reported once.
     */
    @Override
    public void end() {
        if (this.ended) {
            return;
        }
        this.ended = true;
        if (records != null) {
            this.metrics.reportHandleRecordsBatchTook(records, startedRecordsHandle, error);
        }

        if (this.error == null) {
            this.span.setStatus(StatusCode.OK);
        } else {
            var errorType = error.getClass().getCanonicalName();
            this.span.setAttribute(ErrorAttributes.ERROR_TYPE.getKey(), errorType);
        }
        logger.logPollEnd(records, error);
        this.span.addEvent("messaging.poll.result");
        this.span.end();
    }

    /**
     * An error that differs from the one the batch ended with, such as a failed lag refresh after a handled batch, is only logged.
     */
    @Override
    public void observeError(Throwable e) {
        if (this.ended) {
            if (e != this.error) {
                this.logger.logPollEnd(this.records, e);
            }
            return;
        }
        this.error = e;
        this.span.setStatus(StatusCode.ERROR);
    }

    @Override
    public KafkaConsumerRecordObservation observeRecord(ConsumerRecord<?, ?> record) {
        Span span;
        if (context.isTracingEnabled()) {
            span = createSpan(record).startSpan();
            this.span.addLink(span.getSpanContext());
        } else {
            span = Span.getInvalid();
        }

        return new DefaultKafkaConsumerRecordObservation(context, logger, metrics, span, record);
    }

    protected SpanBuilder createSpan(ConsumerRecord<?, ?> record) {
        var root = Context.root();
        var parent = W3CTraceContextPropagator.getInstance().extract(root, record, ConsumerRecordTextMapGetter.INSTANCE);

        var spanBuilder = context.tracer()
            .spanBuilder("process " + record.topic())
            .setSpanKind(SpanKind.CONSUMER)
            .setParent(parent)
            .addLink(span.getSpanContext())
            .setAttribute(MessagingIncubatingAttributes.MESSAGING_SYSTEM, MessagingIncubatingAttributes.MessagingSystemIncubatingValues.KAFKA)
            .setAttribute(MessagingIncubatingAttributes.MESSAGING_OPERATION_NAME, "process")
            .setAttribute(MessagingIncubatingAttributes.MESSAGING_OPERATION_TYPE, MessagingIncubatingAttributes.MessagingOperationTypeIncubatingValues.PROCESS)
            .setAttribute(MessagingIncubatingAttributes.MESSAGING_CLIENT_ID.getKey(), context.clientId())
            .setAttribute(MessagingIncubatingAttributes.MESSAGING_CONSUMER_GROUP_NAME.getKey(), context.groupId())
            .setAttribute(MessagingIncubatingAttributes.MESSAGING_DESTINATION_NAME, record.topic())
            .setAttribute(MessagingIncubatingAttributes.MESSAGING_DESTINATION_PARTITION_ID, String.valueOf(record.partition()))
            .setAttribute(MessagingIncubatingAttributes.MESSAGING_KAFKA_OFFSET, record.offset())
            .setAttribute(SYSTEM_CONFIG_PATH, context.listenerConfig())
            .setAttribute(SYSTEM_NAME_SIMPLE, context.listenerSimpleName())
            .setAttribute(SYSTEM_NAME_CANONICAL, context.listenerCanonicalName());
        try {
            var key = record.key();
            if (key != null && !key.getClass().isArray()) {
                spanBuilder.setAttribute(MessagingIncubatingAttributes.MESSAGING_KAFKA_MESSAGE_KEY, key.toString());
            }
        } catch (Exception ignore) {}
        for (var e : context.config().tracing().attributes().entrySet()) {
            spanBuilder.setAttribute(e.getKey(), e.getValue());
        }
        return spanBuilder;
    }

    private enum ConsumerRecordTextMapGetter implements TextMapGetter<ConsumerRecord<?, ?>> {
        INSTANCE;

        @Override
        public Iterable<String> keys(ConsumerRecord<?, ?> carrier) {
            var set = new HashSet<String>();
            for (var header : carrier.headers()) {
                set.add(header.key());
            }
            return set;

        }

        @Override
        public String get(ConsumerRecord<?, ?> carrier, String key) {
            var header = carrier.headers().lastHeader(key);
            return header != null ? new String(header.value(), StandardCharsets.UTF_8) : null;
        }
    }
}
