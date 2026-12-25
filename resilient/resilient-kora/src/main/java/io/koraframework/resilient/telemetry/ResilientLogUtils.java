package io.koraframework.resilient.telemetry;

import org.jspecify.annotations.Nullable;
import org.slf4j.spi.LoggingEventBuilder;

public final class ResilientLogUtils {

    private ResilientLogUtils() {}

    public static void addException(LoggingEventBuilder event, @Nullable Throwable exception) {
        if (exception != null) {
            event.addKeyValue("exceptionType", exception.getClass().getCanonicalName())
                .addKeyValue("exceptionMessage", exception.getMessage());
        }
    }
}
