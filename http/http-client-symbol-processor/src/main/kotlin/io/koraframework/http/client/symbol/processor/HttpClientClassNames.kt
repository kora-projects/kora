package io.koraframework.http.client.symbol.processor

import com.squareup.kotlinpoet.ClassName

object HttpClientClassNames {
    
    val httpBody = ClassName("io.koraframework.http.common.body", "HttpBody")
    val httpHeaders = ClassName("io.koraframework.http.common.header", "HttpHeaders")
    val httpCookie = ClassName("io.koraframework.http.common.cookie", "Cookie")
    val httpResponseEntity = ClassName("io.koraframework.http.common", "HttpResponseEntity");

    val header = ClassName("io.koraframework.http.common.annotation", "Header")
    val query = ClassName("io.koraframework.http.common.annotation", "Query")
    val path = ClassName("io.koraframework.http.common.annotation", "Path")
    val cookie = ClassName("io.koraframework.http.common.annotation", "Cookie")
    val httpRoute = ClassName("io.koraframework.http.common.annotation", "HttpRoute")
    val interceptWithClassName = ClassName("io.koraframework.http.common.annotation", "InterceptWith")
    val interceptWithContainerClassName = ClassName("io.koraframework.http.common.annotation", "InterceptWith", "InterceptWithContainer")

    val httpClient = ClassName("io.koraframework.http.client.common", "HttpClient")
    val httpClientAnnotation = ClassName("io.koraframework.http.client.common.annotation", "HttpClient")
    val responseCodeMapper = ClassName("io.koraframework.http.client.common.annotation", "ResponseCodeMapper")
    val responseCodeMappers = responseCodeMapper.nestedClass("ResponseCodeMappers")
    val httpClientException = ClassName("io.koraframework.http.client.common.exception", "HttpClientException")
    val httpClientEncoderException = ClassName("io.koraframework.http.client.common.exception", "HttpClientEncoderException")
    val httpClientDecoderException = ClassName("io.koraframework.http.client.common.exception", "HttpClientDecoderException")
    val httpClientResponseException = ClassName("io.koraframework.http.client.common.exception", "HttpClientResponseException")
    val httpClientUnknownException = ClassName("io.koraframework.http.client.common.exception", "HttpClientUnknownException")

    val uriQueryBuilder = ClassName("io.koraframework.http.client.common.request", "UriQueryBuilder");
    val httpClientRequest = ClassName("io.koraframework.http.client.common.request", "HttpClientRequest")
    val httpClientRequestMapper = ClassName("io.koraframework.http.client.common.request.mapper", "HttpClientRequestMapper")
    val httpClientEncoderUtils = ClassName("io.koraframework.http.client.common.util", "EncoderUtils")
    val httpClientResponse = ClassName("io.koraframework.http.client.common.response", "HttpClientResponse")
    val httpClientResponseMapper = ClassName("io.koraframework.http.client.common.response.mapper", "HttpClientResponseMapper")
    val httpClientResponseEntityMapper = ClassName("io.koraframework.http.client.common.response.mapper", "HttpClientResponseEntityMapper");
    val httpClientEitherResponseMapper = ClassName("io.koraframework.http.client.common.response.mapper", "HttpClientEitherResponseMapper")
    val jsonHttpClientResponseMapper = ClassName("io.koraframework.http.client.common.response.mapper", "JsonHttpClientResponseMapper")
    val either = ClassName("io.koraframework.common", "Either")
    val jsonReader = ClassName("io.koraframework.json.common", "JsonReader")
    val json = ClassName("io.koraframework.json.common.annotation", "Json")

    val httpClientTelemetryFactory = ClassName("io.koraframework.http.client.common.telemetry", "HttpClientTelemetryFactory")
    val stringParameterConverter = ClassName("io.koraframework.http.client.common.request", "HttpClientParameterWriter")
    val httpClientOperationConfig = ClassName("io.koraframework.http.client.common.declarative", "HttpClientOperationConfig")
    val declarativeHttpClientConfig = ClassName("io.koraframework.http.client.common.declarative", "DeclarativeHttpClientConfig")
    val telemetryHttpClientConfig = ClassName("io.koraframework.http.client.common.telemetry", "HttpClientTelemetryConfig")

}
