package io.koraframework.http.client.common.response;

import io.koraframework.http.common.HttpResponseEntity;

import java.io.FilterInputStream;
import java.io.IOException;

public final class HttpClientResponseInputStream extends FilterInputStream {
    private final HttpClientResponse response;
    private boolean closed;

    HttpClientResponseInputStream(HttpClientResponse response) {
        super(response.body().asInputStream());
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

    public static <T> T map(HttpClientResponse response, HttpClientResponseMapper<T> mapper) throws IOException {
        T result;
        boolean transferred;
        try {
            result = mapper.apply(response);
            var body = switch (result) {
                case HttpResponseEntity<?> entity -> entity.body();
                case HttpClientStreamingResponse streaming -> streaming.streamingBody();
                case null, default -> result;
            };
            transferred = body instanceof HttpClientResponseInputStream stream && stream.response == response;
        } catch (Throwable failure) {
            try {
                response.close();
            } catch (Throwable closeFailure) {
                if (failure != closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
            }
            throw failure;
        }
        if (!transferred) {
            response.close();
        }
        return result;
    }
}
