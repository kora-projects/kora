package io.koraframework.http.client.common.response.mapper;

import io.koraframework.http.client.common.response.HttpClientResponse;
import io.koraframework.http.common.body.HttpBodyInput;
import io.koraframework.http.common.body.StreamingHttpBodyInput;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;

final class HttpClientResponseBody extends StreamingHttpBodyInput {
    private final HttpBodyInput body;

    HttpClientResponseBody(HttpClientResponse response) {
        this(response, response.body());
    }

    private HttpClientResponseBody(HttpClientResponse response, HttpBodyInput body) {
        super(body.contentType(), body.contentLength(), new HttpClientResponseInputStream(response, body.asInputStream()));
        this.body = body;
    }

    @Nullable
    @Override
    public ByteBuffer getFullContentIfAvailable() {
        return this.body.getFullContentIfAvailable();
    }
}
