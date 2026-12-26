package io.koraframework.s3.client.kora.util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.SortedMap;

public final class UriEncodingUtils {

    private UriEncodingUtils() {}

    public static String getCanonicalizedQueryString(SortedMap<String, String> parameters) {
        if (parameters == null || parameters.isEmpty()) {
            return "";
        }

        var builder = new StringBuilder();
        for (var it = parameters.entrySet().iterator(); it.hasNext(); ) {
            var pair = it.next();
            builder.append(pair.getKey());
            builder.append("=");
            builder.append(pair.getValue());
            if (it.hasNext()) {
                builder.append("&");
            }
        }
        return builder.toString();
    }

    /**
     * Encodes a URI component as required by AWS Signature Version 4: every byte except unreserved characters
     * {@code A-Za-z0-9-_.~} is percent-encoded, space becomes {@code %20}.
     */
    public static String uriEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8)
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~");
    }
}
