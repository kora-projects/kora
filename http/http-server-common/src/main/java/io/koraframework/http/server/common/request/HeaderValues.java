package io.koraframework.http.server.common.request;

import io.koraframework.http.server.common.response.HttpServerResponseException;

import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

final class HeaderValues {

    private HeaderValues() {}

    static void addNotBlank(List<String> headers, Collection<String> result) {
        for (String header : headers) {
            forEachCommaSeparated(header, true, s -> {
                if (!s.isBlank()) {
                    result.add(s);
                }
            });
        }
    }

    static <T> void parse(Collection<String> headers, String name, Function<String, T> parser, Collection<T> result) {
        for (String header : headers) {
            var strippedHeader = header.strip();
            if (!strippedHeader.isEmpty()) {
                forEachCommaSeparated(strippedHeader, true, s -> {
                    if (s.isEmpty()) {
                        throw HttpServerResponseException.of(400, "Header '%s' has invalid value: %s".formatted(name, strippedHeader));
                    }

                    try {
                        result.add(parser.apply(s));
                    } catch (IllegalArgumentException e) {
                        throw HttpServerResponseException.of(400, "Header '%s' has invalid value: %s".formatted(name, s));
                    }
                });
            }
        }
    }

    static <T> void read(Collection<String> headers, String name, HttpServerParameterReader<T> mapping, Collection<T> result) {
        for (String header : headers) {
            var strippedHeader = header.strip();
            if (!strippedHeader.isEmpty()) {
                forEachCommaSeparated(strippedHeader, false, s -> {
                    try {
                        T value = mapping.read(s);
                        result.add(value);
                    } catch (HttpServerResponseException e) {
                        throw e;
                    } catch (Exception e) {
                        throw HttpServerResponseException.of(400, "Header '%s' has invalid value: %s due to: ".formatted(name, s) + e.getMessage());
                    }
                });
            }
        }
    }

    private static void forEachCommaSeparated(String header, boolean strip, Consumer<String> consumer) {
        var start = 0;
        while (start <= header.length()) {
            var end = header.indexOf(',', start);
            if (end == -1) {
                end = header.length();
            }
            var value = header.substring(start, end);
            consumer.accept(strip ? value.strip() : value);
            if (end == header.length()) {
                return;
            }
            start = end + 1;
        }
    }
}
