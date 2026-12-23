package io.koraframework.http.client.common.response;

import org.jspecify.annotations.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;

/** Generated response wrapper for an operation that can return a streamed body. */
public interface HttpClientStreamingResponse extends Closeable {
    @Nullable
    default InputStream streamingBody() {
        return null;
    }

    @Override
    default void close() throws IOException {
        var stream = streamingBody();
        if (stream != null) {
            stream.close();
        }
    }
}
