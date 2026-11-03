package aot;

import io.koraframework.cache.annotation.Cache;
import io.koraframework.cache.annotation.Cacheable;
import io.koraframework.cache.redis.RedisCache;
import io.koraframework.common.annotation.Component;
import io.koraframework.common.annotation.Root;
import io.koraframework.config.common.annotation.ConfigSource;
import io.koraframework.database.cassandra.CassandraRepository;
import io.koraframework.database.cassandra.annotation.EntityCassandra;
import io.koraframework.database.common.annotation.Query;
import io.koraframework.database.common.annotation.Repository;
import io.koraframework.database.jdbc.JdbcRepository;
import io.koraframework.database.jdbc.annotation.EntityJdbc;
import io.koraframework.http.common.annotation.HttpRoute;
import io.koraframework.http.server.common.annotation.HttpController;
import io.koraframework.kafka.common.annotation.KafkaListener;
import io.koraframework.kafka.common.annotation.KafkaPublisher;
import io.koraframework.kafka.common.producer.TransactionalPublisher;
import io.koraframework.scheduling.db.scheduler.annotation.ScheduleDbWithFixedDelay;
import io.koraframework.scheduling.jdk.annotation.ScheduleJdkWithFixedDelay;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jspecify.annotations.Nullable;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public final class Services {

    private Services() {}

    @Repository
    public interface JdbcEntityRepository extends JdbcRepository {
        @EntityJdbc
        record Entity(String id, int value1, @Nullable String value2) {}

        @Query("SELECT * FROM entities WHERE id = :id")
        @Nullable
        Entity findById(String id);

        @Query("SELECT * FROM entities")
        List<Entity> findAll();

        @Query("INSERT INTO entities(id, value1, value2) VALUES (:entity.id, :entity.value1, :entity.value2)")
        void insert(Entity entity);
    }

    @Repository
    public interface CassandraEntityRepository extends CassandraRepository {
        @EntityCassandra
        record Entity(String id, int value1, @Nullable String value2) {}

        @Query("SELECT * FROM entities WHERE id = :id")
        @Nullable
        Entity findById(String id);

        @Query("INSERT INTO entities(id, value1, value2) VALUES (:entity.id, :entity.value1, :entity.value2)")
        void insert(Entity entity);
    }

    @KafkaPublisher("kafka.producer.my-publisher")
    public interface ProducerPublisher {
        void send(ProducerRecord<String, String> record);
    }

    @KafkaPublisher("kafka.producer.my-transactional")
    public interface MyTransactionalPublisher extends TransactionalPublisher<MyTransactionalPublisher.TopicPublisher> {
        @KafkaPublisher("kafka.producer.my-publisher")
        interface TopicPublisher {
            @KafkaPublisher.Topic("kafka.producer.my-topic")
            void send(String value);
        }
    }

    @Component
    public static final class ValueListener {
        @KafkaListener("kafka.consumer.my-listener")
        void process(String value) {}
    }

    @Cache("my-cache")
    public interface SimpleCache extends RedisCache<String, Long> {}

    @Component
    public static class CachedService {
        @Cacheable(SimpleCache.class)
        public Long get(String id) {
            return ThreadLocalRandom.current().nextLong();
        }
    }

    @ConfigSource("my")
    public interface S3Config {
        String bucket();
    }

    @Component
    public static final class Jobs {
        @ScheduleJdkWithFixedDelay(initialDelay = 1, delay = 1, unit = ChronoUnit.HOURS)
        void jdk() {}

        @ScheduleDbWithFixedDelay(name = "aot-tick", config = "jobs.tick")
        public void db() {}
    }

    @Component
    @HttpController
    public static final class StatusController {
        @HttpRoute(method = "GET", path = "/status")
        public String status() {
            return "ok";
        }
    }

    @Root
    @Component
    public static final class AllServices {
        public AllServices(JdbcEntityRepository jdbc, CassandraEntityRepository cassandra, ProducerPublisher producer,
                           MyTransactionalPublisher transactional, CachedService cache, S3Client s3, S3Config s3Config) {}
    }
}
