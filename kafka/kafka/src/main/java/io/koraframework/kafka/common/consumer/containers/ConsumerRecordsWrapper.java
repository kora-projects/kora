package io.koraframework.kafka.common.consumer.containers;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.Deserializer;
import org.jspecify.annotations.NullMarked;

import java.util.*;

@NullMarked
public final class ConsumerRecordsWrapper<K, V> extends ConsumerRecords<K, V> {

    private final ConsumerRecords<byte[], byte[]> realRecords;
    private final Deserializer<K> keyDeserializer;
    private final Deserializer<V> valueDeserializer;

    private final Map<ConsumerRecord<byte[], byte[]>, ConsumerRecordWrapper<K, V>> records = Collections.synchronizedMap(new IdentityHashMap<>());

    public ConsumerRecordsWrapper(ConsumerRecords<byte[], byte[]> realRecords, Deserializer<K> keyDeserializer, Deserializer<V> valueDeserializer) {
        super(Map.of(), Map.of());
        this.realRecords = realRecords;
        this.keyDeserializer = keyDeserializer;
        this.valueDeserializer = valueDeserializer;
    }

    private ConsumerRecord<K, V> wrapRecord(ConsumerRecord<byte[], byte[]> record) {
        return records.computeIfAbsent(record, (r) -> new ConsumerRecordWrapper<>(r, keyDeserializer, valueDeserializer));
    }

    @Override
    public List<ConsumerRecord<K, V>> records(TopicPartition partition) {
        return realRecords.records(partition).stream().map(this::wrapRecord).toList();
    }

    @Override
    public Iterable<ConsumerRecord<K, V>> records(String topic) {
        var result = new ArrayList<ConsumerRecord<K, V>>();
        for (var record : realRecords.records(topic)) {
            result.add(wrapRecord(record));
        }
        return result;
    }

    @Override
    public Map<TopicPartition, OffsetAndMetadata> nextOffsets() {
        return realRecords.nextOffsets();
    }

    @Override
    public Set<TopicPartition> partitions() {
        return realRecords.partitions();
    }

    @Override
    public Iterator<ConsumerRecord<K, V>> iterator() {
        var real = realRecords.iterator();
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return real.hasNext();
            }

            @Override
            public ConsumerRecord<K, V> next() {
                return wrapRecord(real.next());
            }
        };
    }

    @Override
    public int count() {
        return realRecords.count();
    }

    @Override
    public boolean isEmpty() {
        return realRecords.isEmpty();
    }

    public ConsumerRecords<byte[], byte[]> unwrap() {
        return realRecords;
    }

    @Override
    public String toString() {
        return realRecords.toString();
    }
}
