package io.koraframework.s3.client.kora.impl;

import io.koraframework.http.client.common.response.HttpClientResponse;
import io.koraframework.http.common.body.HttpBodyInput;
import io.koraframework.s3.client.kora.exception.S3ClientErrorException;
import io.koraframework.s3.client.kora.exception.S3ClientException;
import io.koraframework.s3.client.kora.exception.S3ClientNoSuchKeyException;
import io.koraframework.s3.client.kora.exception.S3ClientResponseException;
import io.koraframework.s3.client.kora.exception.S3ClientUnknownException;
import io.koraframework.s3.client.kora.impl.xml.S3Error;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class S3ErrorParser {

    private S3ErrorParser() {}

    static S3ClientException parse(HttpClientResponse rs, HttpBodyInput body) {
        try (var is = body.asInputStream()) {
            var bytes = is.readAllBytes();
            try {
                var s3Error = S3Error.fromXml(new ByteArrayInputStream(bytes));
                if ("NoSuchKey".equals(s3Error.code())) {
                    throw new S3ClientNoSuchKeyException(rs.code(), s3Error.code(), s3Error.message(), s3Error.requestId());
                }
                throw new S3ClientErrorException(rs.code(), s3Error.code(), s3Error.message(), s3Error.requestId());
            } catch (S3ClientException e) {
                throw e;
            } catch (Exception e) {
                throw new S3ClientResponseException("Unexpected response from s3: code=%s, body=%s".formatted(rs.code(), new String(bytes, StandardCharsets.UTF_8)), e, rs.code());
            }
        } catch (IOException e) {
            throw new S3ClientUnknownException(e);
        }
    }
}
