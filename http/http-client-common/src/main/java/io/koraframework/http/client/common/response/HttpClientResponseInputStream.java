package io.koraframework.http.client.common.response;

import io.koraframework.common.Either;
import io.koraframework.http.common.HttpResponseEntity;
import org.jspecify.annotations.Nullable;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

public final class HttpClientResponseInputStream extends FilterInputStream {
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

    public static <T> T map(HttpClientResponse response, HttpClientResponseMapper<T> mapper) throws IOException {
        T result;
        boolean transferred;
        try {
            result = mapper.apply(response);
            transferred = ownsResponse(result, response);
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

    private static boolean ownsResponse(@Nullable Object result, HttpClientResponse response) {
        return switch (result) {
            case HttpClientResponseInputStream stream -> stream.response == response;
            case HttpClientResponseBody body -> body.response == response;
            case HttpResponseEntity<?> entity -> ownsResponse(entity.body(), response);
            case Either.Left<?, ?> success -> ownsResponse(success.value(), response);
            case null, default -> false;
        };
    }
}
