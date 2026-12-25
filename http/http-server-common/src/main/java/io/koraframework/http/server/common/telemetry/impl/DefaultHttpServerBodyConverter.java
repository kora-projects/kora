package io.koraframework.http.server.common.telemetry.impl;

import io.koraframework.http.server.common.request.HttpServerRequest;
import io.koraframework.http.server.common.response.HttpServerResponse;
import io.koraframework.http.common.telemetry.HttpBodyLogUtils;
import io.koraframework.logging.common.masking.raw.DataMasker;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DefaultHttpServerBodyConverter {

    private final Map<String, DataMasker> dataMaskers;

    public DefaultHttpServerBodyConverter() {
        this(List.of());
    }

    public DefaultHttpServerBodyConverter(List<DataMasker> dataMaskers) {
        this.dataMaskers = new HashMap<>();
        for (var dataMasker : dataMaskers) {
            this.dataMaskers.put(dataMasker.format(), dataMasker);
        }
    }

    @Nullable
    public String convertRequestBody(HttpServerRequest request, ByteBuffer body, @Nullable String contentType) {
        return convertBody(body, contentType, this.selectRequestDataMasker(request, contentType));
    }

    @Nullable
    public String convertResponseBody(HttpServerRequest request,
                                      HttpServerResponse response,
                                      ByteBuffer body,
                                      @Nullable String contentType) {
        return convertBody(body, contentType, this.selectResponseDataMasker(request, response, contentType));
    }

    @Nullable
    protected String convertBody(ByteBuffer body, @Nullable String contentType, @Nullable DataMasker dataMasker) {
        var charset = detectCharset(contentType);
        return charset == null ? null : HttpBodyLogUtils.toText(body, charset, dataMasker);
    }

    @Nullable
    protected DataMasker selectRequestDataMasker(HttpServerRequest request, @Nullable String contentType) {
        return this.selectDataMasker(contentType);
    }

    @Nullable
    protected DataMasker selectResponseDataMasker(HttpServerRequest request,
                                                  HttpServerResponse response,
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
