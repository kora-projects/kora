package io.koraframework.openapi.generator.common;

import com.palantir.javapoet.ClassName;

public final class Classes {

    private Classes() {}

    // Common
    public static final ClassName nullable = ClassName.get("org.jspecify.annotations", "Nullable");
    public static final ClassName jsonGenerator = ClassName.get("tools.jackson.core", "JsonGenerator");
    public static final ClassName jsonParser = ClassName.get("tools.jackson.core", "JsonParser");

    public static final ClassName config = ClassName.get("io.koraframework.config.common", "Config");
    public static final ClassName configSource = ClassName.get("io.koraframework.config.common.annotation", "ConfigSource");
    public static final ClassName configValueExtractorAnnotation = ClassName.get("io.koraframework.config.common.annotation", "ConfigMapper");
    public static final ClassName configValueException = ClassName.get("io.koraframework.config.common", "ConfigValueException");
    public static final ClassName configValueExtractor = ClassName.get("io.koraframework.config.common.mapper", "ConfigValueMapper");

    public static final ClassName generated = ClassName.get("io.koraframework.common.annotation", "Generated");
    public static final ClassName httpRoute = ClassName.get("io.koraframework.http.common.annotation", "HttpRoute");
    public static final ClassName httpClient = ClassName.get("io.koraframework.http.client.common.annotation", "HttpClient");
    public static final ClassName httpHeaders = ClassName.get("io.koraframework.http.common.header", "HttpHeaders");
    public static final ClassName interceptWith = ClassName.get("io.koraframework.http.common.annotation", "InterceptWith");
    public static final ClassName query = ClassName.get("io.koraframework.http.common.annotation", "Query");
    public static final ClassName path = ClassName.get("io.koraframework.http.common.annotation", "Path");
    public static final ClassName header = ClassName.get("io.koraframework.http.common.annotation", "Header");
    public static final ClassName cookie = ClassName.get("io.koraframework.http.common.annotation", "Cookie");

    public static final ClassName tag = ClassName.get("io.koraframework.common.annotation", "Tag");
    public static final ClassName either = ClassName.get("io.koraframework.common", "Either");
    public static final ClassName component = ClassName.get("io.koraframework.common.annotation", "Component");
    public static final ClassName defaultComponent = ClassName.get("io.koraframework.common.annotation", "DefaultComponent");
    public static final ClassName module = ClassName.get("io.koraframework.common.annotation", "Module");
    public static final ClassName mapping = ClassName.get("io.koraframework.common.annotation", "Mapping");
    public static final ClassName principal = ClassName.get("io.koraframework.common", "Principal");
    public static final ClassName httpResponseEntity = ClassName.get("io.koraframework.http.common", "HttpResponseEntity");
    public static final ClassName principalWithScopes = ClassName.get("io.koraframework.http.common.auth", "PrincipalWithScopes");
    public static final ClassName httpBody = ClassName.get("io.koraframework.http.common.body", "HttpBody");
    public static final ClassName formMultipart = ClassName.get("io.koraframework.http.common.form", "FormMultipart");
    public static final ClassName formPart = formMultipart.nestedClass("FormPart");
    public static final ClassName httpBodyInput = ClassName.get("io.koraframework.http.common.body", "HttpBodyInput");
    public static final ClassName httpBodyOutput = ClassName.get("io.koraframework.http.common.body", "HttpBodyOutput");

    // Client
    public static final ClassName responseCodeMapper = ClassName.get("io.koraframework.http.client.common.annotation", "ResponseCodeMapper");
    public static final ClassName httpClientTokenProvider = ClassName.get("io.koraframework.http.client.common.auth", "HttpClientTokenProvider");
    public static final ClassName basicAuthHttpClientTokenProvider = ClassName.get("io.koraframework.http.client.common.auth", "BasicAuthHttpClientTokenProvider");
    public static final ClassName apiKeyHttpClientInterceptor = ClassName.get("io.koraframework.http.client.common.interceptor", "ApiKeyHttpClientInterceptor");
    public static final ClassName basicAuthHttpClientInterceptor = ClassName.get("io.koraframework.http.client.common.interceptor", "BasicAuthHttpClientInterceptor");
    public static final ClassName bearerAuthHttpClientInterceptor = ClassName.get("io.koraframework.http.client.common.interceptor", "BearerAuthHttpClientInterceptor");
    public static final ClassName httpClientInterceptor = ClassName.get("io.koraframework.http.client.common.interceptor", "HttpClientInterceptor");
    public static final ClassName httpClientInterceptChain = httpClientInterceptor.nestedClass("InterceptChain");

    public static final ClassName httpClientRequest = ClassName.get("io.koraframework.http.client.common.request", "HttpClientRequest");
    public static final ClassName multipartWriter = ClassName.get("io.koraframework.http.client.common.request.form", "MultipartWriterUtils");
    public static final ClassName httpClientRequestMapper = ClassName.get("io.koraframework.http.client.common.request.mapper", "HttpClientRequestMapper");

    public static final ClassName httpClientResponse = ClassName.get("io.koraframework.http.client.common.response", "HttpClientResponse");
    public static final ClassName httpClientResponseMapper = ClassName.get("io.koraframework.http.client.common.response.mapper", "HttpClientResponseMapper");
    public static final ClassName httpClientResponseException = ClassName.get("io.koraframework.http.client.common.exception", "HttpClientResponseException");
    public static final ClassName simpleHttpClientResponse = ClassName.get("io.koraframework.http.client.common.response", "SimpleHttpClientResponse");
    public static final ClassName stringParameterConverter = ClassName.get("io.koraframework.http.client.common.request", "HttpClientParameterWriter");
    public static final ClassName enumStringParameterConverter = ClassName.get("io.koraframework.http.client.common.request.mapper", "EnumHttpClientParameterWriter");

    // Server
    public static final ClassName httpController = ClassName.get("io.koraframework.http.server.common.annotation", "HttpController");
    public static final ClassName httpServerRequest = ClassName.get("io.koraframework.http.server.common.request", "HttpServerRequest");
    public static final ClassName httpServerResponse = ClassName.get("io.koraframework.http.server.common.response", "HttpServerResponse");
    public static final ClassName httpServerInterceptor = ClassName.get("io.koraframework.http.server.common.interceptor", "HttpServerInterceptor");
    public static final ClassName httpServerResponseException = ClassName.get("io.koraframework.http.server.common.response", "HttpServerResponseException");
    public static final ClassName httpServerPrincipalExtractor = ClassName.get("io.koraframework.http.server.common.auth", "HttpServerPrincipalExtractor");
    public static final ClassName httpServerInterceptChain = httpServerInterceptor.nestedClass("InterceptChain");

    public static final ClassName stringParameterReader = ClassName.get("io.koraframework.http.server.common.request", "HttpServerParameterReader");
    public static final ClassName httpServerRequestMapper = ClassName.get("io.koraframework.http.server.common.request.mapper", "HttpServerRequestMapper");
    public static final ClassName httpServerResponseMapper = ClassName.get("io.koraframework.http.server.common.response.mapper", "HttpServerResponseMapper");
    public static final ClassName enumStringParameterReader = ClassName.get("io.koraframework.http.server.common.request.mapper", "EnumHttpServerParameterReader");

    // Validation
    public static final ClassName valid = ClassName.get("io.koraframework.validation.common.annotation", "Valid");
    public static final ClassName validate = ClassName.get("io.koraframework.validation.common.annotation", "Validate");
    public static final ClassName range = ClassName.get("io.koraframework.validation.common.annotation", "Range");
    public static final ClassName min = ClassName.get("io.koraframework.validation.common.annotation", "Min");
    public static final ClassName max = ClassName.get("io.koraframework.validation.common.annotation", "Max");
    public static final ClassName positive = ClassName.get("io.koraframework.validation.common.annotation", "Positive");
    public static final ClassName positiveOrZero = ClassName.get("io.koraframework.validation.common.annotation", "PositiveOrZero");
    public static final ClassName negative = ClassName.get("io.koraframework.validation.common.annotation", "Negative");
    public static final ClassName negativeOrZero = ClassName.get("io.koraframework.validation.common.annotation", "NegativeOrZero");
    public static final ClassName size = ClassName.get("io.koraframework.validation.common.annotation", "Size");
    public static final ClassName pattern = ClassName.get("io.koraframework.validation.common.annotation", "Pattern");
    public static final ClassName boundary = ClassName.get("io.koraframework.validation.common.annotation", "Range", "Boundary");
    public static final ClassName validationHttpServerInterceptor = ClassName.get("io.koraframework.validation.module.http.server", "ValidationHttpServerInterceptor");

    // Json
    public static final ClassName json = ClassName.get("io.koraframework.json.common.annotation", "Json");
    public static final ClassName jsonField = ClassName.get("io.koraframework.json.common.annotation", "JsonField");
    public static final ClassName jsonInclude = ClassName.get("io.koraframework.json.common.annotation", "JsonInclude");
    public static final ClassName jsonWriterAnnotation = ClassName.get("io.koraframework.json.common.annotation", "JsonWriter");
    public static final ClassName jsonReaderAnnotation = ClassName.get("io.koraframework.json.common.annotation", "JsonReader");
    public static final ClassName jsonDiscriminatorField = ClassName.get("io.koraframework.json.common.annotation", "JsonDiscriminatorField");
    public static final ClassName jsonDiscriminatorValue = ClassName.get("io.koraframework.json.common.annotation", "JsonDiscriminatorValue");
    public static final ClassName jsonNullable = ClassName.get("io.koraframework.json.common", "JsonNullable");
    public static final ClassName jsonWriter = ClassName.get("io.koraframework.json.common", "JsonWriter");
    public static final ClassName enumJsonWriter = ClassName.get("io.koraframework.json.common", "EnumJsonWriter");
    public static final ClassName jsonReader = ClassName.get("io.koraframework.json.common", "JsonReader");
    public static final ClassName enumJsonReader = ClassName.get("io.koraframework.json.common", "EnumJsonReader");
}
