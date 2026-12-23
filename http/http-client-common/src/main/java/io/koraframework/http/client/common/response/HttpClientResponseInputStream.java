package io.koraframework.http.client.common.response;

import io.koraframework.http.common.HttpResponseEntity;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

public final class HttpClientResponseInputStream extends FilterInputStream {
    private static final ScopedValue<Mapping> MAPPING = ScopedValue.newInstance();

    private static final class Mapping {
        private final HttpClientResponse response;
        private Object result;

        private Mapping(HttpClientResponse response) {
            this.response = response;
        }
    }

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

    public static <T> T transfer(HttpClientResponse response, InputStream content, T result) {
        if (content instanceof HttpClientResponseInputStream stream && stream.response == response && MAPPING.isBound()) {
            var mapping = MAPPING.get();
            if (mapping.response == response) {
                mapping.result = result;
            }
        }
        return result;
    }

    public static <T> T map(HttpClientResponse response, HttpClientResponseMapper<T> mapper) throws IOException {
        var mapping = new Mapping(response);
        T result;
        boolean transferred;
        try {
            result = ScopedValue.where(MAPPING, mapping).call(() -> mapper.apply(response));
            var body = result instanceof HttpResponseEntity<?> entity ? entity.body() : result;
            transferred = (result != null && mapping.result == result)
                || (body instanceof HttpClientResponseInputStream stream && stream.response == response);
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
