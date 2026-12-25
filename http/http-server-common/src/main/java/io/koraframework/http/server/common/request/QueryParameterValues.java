package io.koraframework.http.server.common.request;

import io.koraframework.http.server.common.response.HttpServerResponseException;

import java.util.Collection;
import java.util.function.Function;

final class QueryParameterValues {

    private QueryParameterValues() {}

    static <T> void parse(Collection<String> params, String name, Function<String, T> parser, Collection<T> result) {
        for (var param : params) {
            if (param != null) {
                param = param.strip();
                if (param.isEmpty()) {
                    throw HttpServerResponseException.of(400, "Query parameter '%s' has invalid blank string value".formatted(name));
                }
                try {
                    result.add(parser.apply(param));
                } catch (IllegalArgumentException e) {
                    throw HttpServerResponseException.of(400, "Query parameter '%s' has invalid value: %s".formatted(name, param));
                }
            }
        }
    }

    static <T> void read(Collection<String> params, String name, HttpServerParameterReader<T> mapping, Collection<T> result) {
        for (var param : params) {
            if (param != null) {
                try {
                    T value = mapping.read(param);
                    result.add(value);
                } catch (HttpServerResponseException e) {
                    throw e;
                } catch (Exception e) {
                    throw HttpServerResponseException.of(400, "Query parameter '%s' has invalid value: %s".formatted(name, param));
                }
            }
        }
    }
}
