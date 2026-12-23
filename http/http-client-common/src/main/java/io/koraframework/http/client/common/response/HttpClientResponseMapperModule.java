package io.koraframework.http.client.common.response;

import io.koraframework.common.Either;
import io.koraframework.common.annotation.DefaultComponent;
import io.koraframework.http.client.common.response.mapper.HttpClientEitherResponseMapper;
import io.koraframework.http.client.common.response.mapper.JsonHttpClientResponseMapper;
import io.koraframework.http.common.HttpResponseEntity;
import io.koraframework.http.common.body.HttpBodyCharset;
import io.koraframework.http.common.body.HttpBodyInput;
import io.koraframework.json.common.JsonReader;
import io.koraframework.json.common.annotation.Json;

import java.io.InputStream;
import java.nio.ByteBuffer;

public interface HttpClientResponseMapperModule {

    @DefaultComponent
    default HttpClientResponseMapper<String> httpClientResponseStringMapper() {
        return response -> {
            try (var body = response.body()) {
                var contentType = body.contentType();
                if (contentType == null) {
                    contentType = response.headers().getFirst("content-type");
                }
                return new String(body.asInputStream().readAllBytes(), HttpBodyCharset.fromContentType(contentType));
            }
        };
    }

    @DefaultComponent
    default HttpClientResponseMapper<byte[]> httpClientResponseByteArrayMapper() {
        return response -> {
            try (var body = response.body()) {
                return body.asInputStream().readAllBytes();
            }
        };
    }

    @DefaultComponent
    default HttpClientResponseMapper<ByteBuffer> httpClientResponseByteBufferMapper() {
        return response -> {
            try (var body = response.body()) {
                return ByteBuffer.wrap(body.asInputStream().readAllBytes());
            }
        };
    }

    @DefaultComponent
    default HttpClientResponseMapper<InputStream> httpClientResponseInputStreamMapper() {
        return HttpClientResponseInputStream::new;
    }

    @DefaultComponent
    default HttpClientResponseMapper<HttpBodyInput> httpClientResponseBodyInputMapper() {
        return HttpClientResponseBody::new;
    }

    @DefaultComponent
    default <T> HttpClientResponseMapper<HttpResponseEntity<T>> httpClientResponseEntityResponseMapper(HttpClientResponseMapper<T> mapper) {
        return response -> HttpResponseEntity.of(response.code(), response.headers(), mapper.apply(response));
    }

    @Json
    @DefaultComponent
    default <T> HttpClientResponseMapper<HttpResponseEntity<T>> httpClientResponseJsonEntityResponseMapper(JsonReader<T> reader) {
        var delegate = new JsonHttpClientResponseMapper<>(reader);
        return response -> HttpResponseEntity.of(response.code(), response.headers(), delegate.apply(response));
    }

    @DefaultComponent
    default <T, E> HttpClientResponseMapper<Either<T, E>> httpClientEitherResponseMapper(HttpClientResponseMapper<T> successMapper,
                                                                                         HttpClientResponseMapper<E> errorMapper) {
        return new HttpClientEitherResponseMapper<>(successMapper, errorMapper);
    }

    @Json
    @DefaultComponent
    default <T, E> HttpClientResponseMapper<Either<T, E>> httpClientJsonEitherResponseMapper(@Json HttpClientResponseMapper<T> successMapper,
                                                                                             @Json HttpClientResponseMapper<E> errorMapper) {
        return new HttpClientEitherResponseMapper<>(successMapper, errorMapper);
    }

    @Json
    @DefaultComponent
    default <T, E> HttpClientResponseMapper<HttpResponseEntity<Either<T, E>>> httpClientJsonEitherResponseEntityResponseMapper(@Json HttpClientResponseMapper<T> successMapper,
                                                                                                                               @Json HttpClientResponseMapper<E> errorMapper) {
        var delegate = httpClientJsonEitherResponseMapper(successMapper, errorMapper);
        return response -> HttpResponseEntity.of(response.code(), response.headers(), delegate.apply(response));
    }

    @Json
    @DefaultComponent
    default <T> JsonHttpClientResponseMapper<T> httpClientResponseJsonMapper(JsonReader<T> reader) {
        return new JsonHttpClientResponseMapper<>(reader);
    }
}
