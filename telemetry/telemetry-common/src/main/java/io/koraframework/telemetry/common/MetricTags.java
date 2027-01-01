package io.koraframework.telemetry.common;

import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.opentelemetry.semconv.ErrorAttributes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Objects;

public final class MetricTags {

    private MetricTags() {}

    public static Tags configured(TelemetryConfig.MetricsConfig config) {
        var configTags = config.tags();
        var tags = new ArrayList<Tag>(configTags.size());
        for (var tag : configTags.entrySet()) {
            tags.add(Tag.of(tag.getKey(), tag.getValue()));
        }
        return Tags.of(tags);
    }

    public static Tag errorType(@Nullable Class<? extends Throwable> errorType) {
        var value = errorType == null ? "" : Objects.requireNonNullElseGet(errorType.getCanonicalName(), errorType::getName);
        return Tag.of(ErrorAttributes.ERROR_TYPE.getKey(), value);
    }
}
