package io.koraframework.http.client.common.telemetry.impl;

import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.HttpClientResponse;
import io.koraframework.http.common.telemetry.HttpBodyLogUtils;
import io.koraframework.logging.common.masking.raw.DataMasker;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DefaultHttpClientBodyConverter {

    private final Map<String, DataMasker> dataMaskers;

    public DefaultHttpClientBodyConverter() {
        this(List.of());
    }

    public DefaultHttpClientBodyConverter(List<DataMasker> dataMaskers) {
        this.dataMaskers = new HashMap<>();
        for (var dataMasker : dataMaskers) {
            this.dataMaskers.put(dataMasker.format(), dataMasker);
        }
    }

    @Nullable
    public String convertRequestBody(String clientConfigPath,
                                     String clientCanonicalName,
                                     HttpClientRequest request,
                                     ByteBuffer body,
                                     @Nullable String contentType) {
        return convertBody(body, contentType, this.selectRequestDataMasker(clientConfigPath, clientCanonicalName, request, contentType));
    }

    @Nullable
    public String convertResponseBody(String clientConfigPath,
                                      String clientCanonicalName,
                                      HttpClientResponse response,
                                      ByteBuffer body,
                                      @Nullable String contentType) {
        return convertBody(body, contentType, this.selectResponseDataMasker(clientConfigPath, clientCanonicalName, response, contentType));
    }

    @Nullable
    protected String convertBody(ByteBuffer body, @Nullable String contentType, @Nullable DataMasker dataMasker) {
        var charset = detectCharset(contentType);
        return charset == null ? null : HttpBodyLogUtils.toText(body, charset, dataMasker);
    }

    @Nullable
    protected DataMasker selectRequestDataMasker(String clientConfigPath,
                                                 String clientCanonicalName,
                                                 HttpClientRequest request,
                                                 @Nullable String contentType) {
        return this.selectDataMasker(contentType);
    }

    @Nullable
    protected DataMasker selectResponseDataMasker(String clientConfigPath,
                                                  String clientCanonicalName,
                                                  HttpClientResponse response,
                                                  @Nullable String contentType) {
        return this.selectDataMasker(contentType);
    }

    @Nullable
    protected DataMasker selectDataMasker(@Nullable String contentType) {
        return this.dataMaskers.get(detectFormat(contentType));
    }

    @Nullable
    protected Charset detectCharset(String contentType) {
        return HttpBodyLogUtils.detectCharset(contentType);
    }

    @Nullable
    protected String detectFormat(@Nullable String contentType) {
        return HttpBodyLogUtils.detectFormat(contentType);
    }
}
