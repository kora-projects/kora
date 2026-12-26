package io.koraframework.http.client.common.response.mapper;

import io.koraframework.common.annotation.Mapping;
import io.koraframework.http.client.common.exception.HttpClientDecoderException;
import io.koraframework.http.client.common.response.HttpClientResponse;
import org.jspecify.annotations.Nullable;

import java.io.Closeable;
import java.io.IOException;

public interface HttpClientResponseMapper<T> extends Mapping.MappingFunction {

    /**
     * Maps the HTTP response. If the declared client return type carries a {@link Closeable},
     * the client transfers ownership on a successful, non-null result. This includes a body
     * inside an HTTP response entity or the success branch of an Either.
     * The returned resource must close the response, or the mapper must close the response
     * before returning an independent resource. The generated client closes the response
     * on mapping failure, an empty result, or the error branch of an Either.
     */
    @Nullable
    T apply(HttpClientResponse response) throws IOException, HttpClientDecoderException;
}
