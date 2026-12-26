package io.koraframework.kafka.common.consumer.containers.handlers;

import io.koraframework.kafka.common.consumer.telemetry.KafkaConsumerPollObservation;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecords;

@FunctionalInterface
public interface BaseKafkaRecordsHandler<K,V> {

    /**
     * Handles one polled batch and reports its outcome through the observation in this order:
     * {@link KafkaConsumerPollObservation#observeRecords} before handling, {@link KafkaConsumerPollObservation#observeError} if handling fails,
     * then {@link KafkaConsumerPollObservation#end}. The batch is counted by the first {@code end()}, so an error has to be reported before it.
     * If this method throws and the observation has not been ended, the container reports the error and ends the observation itself.
     *
     * @param observation   telemetry of the batch
     * @param records       consumed records to handle by kafka consumer
     * @param consumer      consumer that consumer records
     * @param commitAllowed if true that commit is allowed for consumer
     */
    void handle(KafkaConsumerPollObservation observation, ConsumerRecords<K, V> records, Consumer<K, V> consumer, boolean commitAllowed);
}
