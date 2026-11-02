package io.koraframework.config.common.util;

import io.koraframework.config.common.ConfigValue;
import io.koraframework.config.common.ConfigValueOrigin;
import io.koraframework.config.common.ConfigValuePath;
import io.koraframework.config.common.PathElement;
import io.koraframework.config.common.origin.ConfigOrigin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

/**
 * <b>Русский</b>: Конфигурация в режиме тренировки AOT-кэша ({@code -Dkora.aot.training=true}): обязательная ссылка
 * {@code ${VAR}}, которая ничем не разрешается, не роняет разбор конфигурации, а получает значение-заглушку.
 * Строка подбирается по ключу и имени ссылки: адреса указывают на порт технологии по умолчанию на localhost, где
 * их может обслуживать фейк, учётные данные равны {@code postgres}. Число, логическое значение, длительность и
 * перечисление на месте заглушки получают значение по умолчанию своего типа.
 * <hr>
 * <b>English</b>: Configuration of an AOT cache training run ({@code -Dkora.aot.training=true}): a required
 * {@code ${VAR}} reference that resolves to nothing does not fail the configuration, it gets a placeholder value.
 * The string is picked by the key and the reference name: addresses point to the default port of the technology on
 * localhost, where a fake can serve it, credentials are {@code postgres}. A number, boolean, duration or enum read
 * from a placeholder gets the default of its type.
 */
public final class AotTrainingConfig {

    private static final Logger logger = LoggerFactory.getLogger(AotTrainingConfig.class);

    private AotTrainingConfig() { }

    /**
     * Origin of a placeholder value, the value itself is the string picked for the key.
     */
    public record PlaceholderOrigin(ConfigOrigin config, ConfigValuePath path, String reference) implements ConfigValueOrigin {}

    public static boolean enabled() {
        return Boolean.getBoolean("kora.aot.training");
    }

    public static boolean isPlaceholder(ConfigValue<?> value) {
        return value.origin() instanceof PlaceholderOrigin;
    }

    public static ConfigValue.StringValue placeholder(ConfigValueOrigin origin, String reference) {
        var value = placeholderString(origin.path(), reference);
        logger.warn("AOT training: config reference '${{}}' at path '{}' is not set, '{}' is used instead", reference, origin.path(), value);
        return new ConfigValue.StringValue(new PlaceholderOrigin(origin.config(), origin.path(), reference), value);
    }

    /**
     * A port of zero lets a server pick any free port, every other count gets one, so pools and thread counts stay valid.
     */
    public static Number placeholderNumber(ConfigValue<?> value) {
        return normalize(lastKey(value.origin().path())).contains("port") ? 0 : 1;
    }

    static String placeholderString(ConfigValuePath path, String reference) {
        var key = normalize(lastKey(path));
        var fullPath = normalize(path.toString());
        var ref = normalize(reference);
        if (key.contains("password") || key.equals("pass") || key.contains("secret")) {
            return "postgres";
        }
        if (key.contains("user") || key.equals("login")) {
            return "postgres";
        }
        if (key.contains("keyspace")) {
            return "kora";
        }
        if (key.equals("dc") || key.contains("datacenter")) {
            return "datacenter1";
        }
        if (key.equals("jdbcurl") || ref.contains("jdbc")) {
            return "jdbc:postgresql://127.0.0.1:5432/postgres";
        }
        if (key.contains("bootstrapservers") || ref.contains("bootstrap") || ref.contains("kafka")) {
            return "127.0.0.1:9092";
        }
        if (key.equals("contactpoints") || ref.contains("cassandra")) {
            return "127.0.0.1:9042";
        }
        if (!isAddress(key)) {
            return "kora";
        }
        if (fullPath.contains("lettuce") || fullPath.contains("redis") || ref.contains("redis")) {
            return "redis://127.0.0.1:6379";
        }
        if (fullPath.contains("zeebe")) {
            return fullPath.contains("rest") || ref.contains("rest") ? "http://127.0.0.1:8088" : "http://127.0.0.1:26500";
        }
        if (fullPath.contains("tracing") || fullPath.contains("otlp") || ref.contains("otlp") || ref.contains("collector")) {
            return "http://127.0.0.1:4317";
        }
        if (fullPath.contains("grpc")) {
            return "http://127.0.0.1:50051";
        }
        return "http://127.0.0.1:9000";
    }

    private static boolean isAddress(String key) {
        return key.endsWith("url") || key.endsWith("uri") || key.endsWith("endpoint") || key.endsWith("address") || key.endsWith("host");
    }

    private static String lastKey(ConfigValuePath path) {
        for (var p = path; p != null && p.last() != null; p = p.prev()) {
            if (p.last() instanceof PathElement.Key key) {
                return key.name();
            }
        }
        return "";
    }

    private static String normalize(String s) {
        var sb = new StringBuilder(s.length());
        for (var c : s.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }
}
