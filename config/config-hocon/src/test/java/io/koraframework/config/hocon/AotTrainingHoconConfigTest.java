package io.koraframework.config.hocon;

import com.typesafe.config.ConfigFactory;
import io.koraframework.config.common.mapper.DurationConfigValueMapper;
import io.koraframework.config.common.mapper.EnumConfigValueMapper;
import io.koraframework.config.common.origin.SimpleConfigOrigin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * With -Dkora.aot.training=true a required reference that is not set gets a placeholder instead of failing the config.
 */
class AotTrainingHoconConfigTest {

    private static final String HOCON = """
        db {
          jdbcUrl = ${AOT_TEST_MISSING_JDBC_URL}
          username = ${AOT_TEST_MISSING_USER}
          password = ${AOT_TEST_MISSING_PASS}
          poolName = "kora"
        }
        kafka.consumer.listener.driverProperties {
          "bootstrap.servers" = ${AOT_TEST_MISSING_BOOTSTRAP}
        }
        lettuce.uri = ${AOT_TEST_MISSING_REDIS}
        s3.url = ${AOT_TEST_MISSING_S3}
        server.port = ${AOT_TEST_MISSING_PORT}
        pool.size = ${AOT_TEST_MISSING_SIZE}
        timeout = ${AOT_TEST_MISSING_TIMEOUT}
        unit = ${AOT_TEST_MISSING_UNIT}
        optional = ${?AOT_TEST_MISSING_OPTIONAL}
        bucket = ${AOT_TEST_MISSING_BUCKET}
        set = "set"
        """;

    @BeforeEach
    void enableTraining() {
        System.setProperty("kora.aot.training", "true");
    }

    @AfterEach
    void disableTraining() {
        System.clearProperty("kora.aot.training");
    }

    private io.koraframework.config.common.Config load() {
        var module = new HoconConfigModule() {};
        var hocon = module.applicationConfigHocon(ConfigFactory.parseString(HOCON));
        return HoconConfigFactory.fromHocon(new SimpleConfigOrigin("test"), hocon).resolve();
    }

    @Test
    void addressesPointToLocalhostDefaultPorts() {
        var config = load();

        assertThat(config.get("db.jdbcUrl").asString()).isEqualTo("jdbc:postgresql://127.0.0.1:5432/postgres");
        assertThat(config.get("db.username").asString()).isEqualTo("postgres");
        assertThat(config.get("db.password").asString()).isEqualTo("postgres");
        assertThat(config.get("db.poolName").asString()).isEqualTo("kora");
        assertThat(config.get("kafka.consumer.listener.driverProperties").asObject().get("bootstrap.servers").asString()).isEqualTo("127.0.0.1:9092");
        assertThat(config.get("lettuce.uri").asString()).isEqualTo("redis://127.0.0.1:6379");
        assertThat(config.get("s3.url").asString()).isEqualTo("http://127.0.0.1:9000");
        assertThat(config.get("bucket").asString()).isEqualTo("kora");
        assertThat(config.get("optional").isNull()).isTrue();
    }

    @Test
    void typedValuesGetDefaults() {
        var config = load();

        assertThat(config.get("server.port").asNumber()).isEqualTo(0);
        assertThat(config.get("pool.size").asNumber()).isEqualTo(1);
        assertThat(new DurationConfigValueMapper().map(config.get("timeout"))).isEqualTo(Duration.ofSeconds(1));
        assertThat(new EnumConfigValueMapper<>(TimeUnit.class).map(config.get("unit"))).isEqualTo(TimeUnit.NANOSECONDS);
    }

    @Test
    void withoutTrainingMissingReferenceFails() {
        System.clearProperty("kora.aot.training");

        assertThatThrownBy(this::load).hasMessageContaining("AOT_TEST_MISSING");
    }
}
