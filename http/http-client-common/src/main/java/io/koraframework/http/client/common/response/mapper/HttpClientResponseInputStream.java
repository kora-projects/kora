package io.koraframework.http.client.common.response.mapper;

import io.koraframework.http.client.common.response.HttpClientResponse;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

final class HttpClientResponseInputStream extends FilterInputStream {
    private final HttpClientResponse response;
    private boolean closed;

    HttpClientResponseInputStream(HttpClientResponse response) {
        this(response, response.body().asInputStream());
    }

    HttpClientResponseInputStream(HttpClientResponse response, InputStream input) {
        super(input);
        this.response = response;
    }

    @Override
    public synchronized void close() throws IOException {
        if (!this.closed) {
            this.closed = true;
            var stream = this.in;
            try (stream) {
                this.response.close();
            }
        }
    }
}
