package io.koraframework.application.graph.internal;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * AOT cache training run ({@code -XX:AOTCacheOutput} with {@code -Dkora.aot.training=true}): the graph keeps initializing
 * when a component fails, and no single wait, neither the init of a node nor the release on exit, takes longer than
 * {@code kora.aot.training.stageTimeout}: {@code 2s} by default, also {@code 500ms}, {@code 1m} or ISO-8601 {@code PT2S}.
 */
public final class AotTraining {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(2);

    private AotTraining() { }

    public static boolean enabled() {
        return Boolean.getBoolean("kora.aot.training");
    }

    public static Duration stageTimeout() {
        var value = System.getProperty("kora.aot.training.stageTimeout");
        if (value == null || value.isBlank()) {
            return DEFAULT_TIMEOUT;
        }
        try {
            return parse(value.trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid kora.aot.training.stageTimeout '%s', expected a duration such as 2s, 500ms or PT2S".formatted(value), e);
        }
    }

    static Duration parse(String value) {
        if (value.toUpperCase(Locale.ROOT).startsWith("P")) {
            return Duration.parse(value);
        }
        var unitStart = 0;
        while (unitStart < value.length() && (Character.isDigit(value.charAt(unitStart)) || value.charAt(unitStart) == '.')) {
            unitStart++;
        }
        var amount = Double.parseDouble(value.substring(0, unitStart));
        var millis = switch (value.substring(unitStart).trim().toLowerCase(Locale.ROOT)) {
            case "", "ms" -> amount;
            case "s" -> amount * 1_000;
            case "m" -> amount * 60_000;
            default -> throw new DateTimeParseException("Unknown duration unit", value, unitStart);
        };
        return Duration.ofMillis(Math.round(millis));
    }
}
