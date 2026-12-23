package io.koraframework.http.client.common.response;

import org.jspecify.annotations.Nullable;

import java.io.InputStream;

/** Exposes the stream that owns the HTTP response, when present. The caller closes the stream. */
public interface HttpClientStreamingResponse {
    @Nullable
    default InputStream streamingBody() {
        return null;
    }
}
