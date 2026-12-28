package io.koraframework.s3.client.kora.impl;

import io.koraframework.http.client.common.request.HttpClientRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

final class SigV4Verifier {

    private SigV4Verifier() {}

    static void assertSigned(HttpClientRequest request, String secretKey) throws GeneralSecurityException {
        var authorization = Objects.requireNonNull(request.headers().getFirst("authorization"));
        var scope = parameter(authorization, "Credential").split("/", 2)[1];
        var signedHeaders = List.of(parameter(authorization, "SignedHeaders").split(";"));

        for (var header : request.headers()) {
            if (header.getKey().startsWith("x-amz-")) {
                assertThat(signedHeaders).as("signed headers").contains(header.getKey());
            }
        }

        var canonicalRequest = String.join("\n",
            request.method(),
            request.uri().getRawPath(),
            canonicalQuery(request.uri().getRawQuery()),
            signedHeaders.stream().map(name -> name + ":" + headerValue(request, name) + "\n").collect(Collectors.joining()),
            String.join(";", signedHeaders),
            headerValue(request, "x-amz-content-sha256")
        );
        var stringToSign = String.join("\n",
            "AWS4-HMAC-SHA256",
            headerValue(request, "x-amz-date"),
            scope,
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonicalRequest.getBytes(StandardCharsets.UTF_8)))
        );
        var key = ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8);
        for (var scopePart : scope.split("/")) {
            key = hmac(key, scopePart);
        }

        assertThat(parameter(authorization, "Signature"))
            .as("signature of %s %s, canonical request:\n%s", request.method(), request.uri(), canonicalRequest)
            .isEqualTo(HexFormat.of().formatHex(hmac(key, stringToSign)));
    }

    private static String parameter(String authorization, String name) {
        return authorization.replaceFirst(".*[ ,]" + name + "=", "").replaceFirst(",.*", "");
    }

    private static String headerValue(HttpClientRequest request, String name) {
        var value = request.headers().getFirst(name);
        if (value == null && name.equals("content-length")) {
            return Long.toString(request.body().contentLength());
        }
        return value;
    }

    private static String canonicalQuery(String rawQuery) {
        if (rawQuery == null) {
            return "";
        }
        return Arrays.stream(rawQuery.split("&"))
            .map(parameter -> parameter.split("=", 2))
            .map(parameter -> canonicalEncode(parameter[0]) + "=" + (parameter.length == 1 ? "" : canonicalEncode(parameter[1])))
            .sorted()
            .collect(Collectors.joining("&"));
    }

    private static String canonicalEncode(String rawValue) {
        var result = new StringBuilder();
        for (var b : URLDecoder.decode(rawValue, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8)) {
            if (b >= 'A' && b <= 'Z' || b >= 'a' && b <= 'z' || b >= '0' && b <= '9' || "-._~".indexOf(b) >= 0) {
                result.append((char) b);
            } else {
                result.append("%%%02X".formatted(b));
            }
        }
        return result.toString();
    }

    private static byte[] hmac(byte[] key, String data) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }
}
