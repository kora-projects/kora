package io.koraframework.http.server.common.router;

import io.koraframework.http.common.body.HttpBodyInput;
import io.koraframework.http.common.header.HttpHeaders;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

public interface UnroutedHttpRequest {

    String host();

    String scheme();

    String method();

    String path();

    /**
     * Supplies parameter values for ranges in {@link #path()} when the transport needs to
     * preserve encoding information that is absent from the matching path.
     */
    @Nullable
    default PathParameterExtractor pathParameterExtractor() {
        return null;
    }

    @FunctionalInterface
    interface PathParameterExtractor {
        String extract(int start, int end);
    }

    HttpHeaders headers();

    Map<String, List<String>> queryParams();

    HttpBodyInput body();

    long requestStartTimeInNanos();
}
