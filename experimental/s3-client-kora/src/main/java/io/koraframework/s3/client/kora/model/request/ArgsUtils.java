package io.koraframework.s3.client.kora.model.request;

import org.jspecify.annotations.Nullable;

import java.util.function.BiConsumer;

final class ArgsUtils {

    private ArgsUtils() {}

    static void header(BiConsumer<String, String> headers, String name, @Nullable String value) {
        if (value != null) {
            headers.accept(name, value);
        }
    }

    static void sseCustomerHeaders(BiConsumer<String, String> headers, @Nullable String algorithm, @Nullable String key, @Nullable String keyMD5) {
        header(headers, "x-amz-server-side-encryption-customer-algorithm", algorithm);
        header(headers, "x-amz-server-side-encryption-customer-key", key);
        header(headers, "x-amz-server-side-encryption-customer-key-md5", keyMD5);
    }

    static void appendQueryParameter(StringBuilder query, String prefix, @Nullable Object value) {
        if (value == null) {
            return;
        }
        if (!query.isEmpty()) {
            query.append('&');
        }
        query.append(prefix).append(value);
    }
}
