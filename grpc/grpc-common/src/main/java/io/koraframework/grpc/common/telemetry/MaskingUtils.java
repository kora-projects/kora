package io.koraframework.grpc.common.telemetry;

import io.grpc.Metadata;
import io.koraframework.logging.common.masking.MaskingStrategy;

import java.util.Base64;
import java.util.Set;

public final class MaskingUtils {

    private MaskingUtils() { }

    public static String toMaskedString(Set<String> maskedHeaders, MaskingStrategy maskingStrategy, Metadata metadata) {
        var result = new StringBuilder();
        for (var key : metadata.keys()) {
            if (key.endsWith(Metadata.BINARY_HEADER_SUFFIX)) {
                var values = metadata.getAll(Metadata.Key.of(key, Metadata.BINARY_BYTE_MARSHALLER));
                if (values != null) {
                    for (var value : values) {
                        appendMetadata(result, key, maskedHeaders.contains(key)
                            ? maskingStrategy.mask(value)
                            : Base64.getEncoder().encodeToString(value));
                    }
                }
            } else {
                var values = metadata.getAll(Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER));
                if (values != null) {
                    for (var value : values) {
                        appendMetadata(result, key, maskedHeaders.contains(key)
                            ? maskingStrategy.mask(value)
                            : value);
                    }
                }
            }
        }
        return result.toString();
    }

    private static void appendMetadata(StringBuilder result, String key, String value) {
        if (!result.isEmpty()) {
            result.append('\n');
        }
        result.append(key).append(": ").append(value);
    }
}
