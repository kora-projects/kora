package io.koraframework.s3.client.kora.impl;

import io.koraframework.s3.client.kora.S3Client;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class KnownSizeAwsChunkedHttpBodyTest {
    @ParameterizedTest
    @ValueSource(ints = {0, 16, 17})
    void writesChecksumTrailersWithCrlfAndMatchingContentLength(int length) throws IOException {
        var writer = new S3Client.ContentWriter() {
            @Override
            public long length() {
                return length;
            }

            @Override
            public void write(OutputStream stream) throws IOException {
                stream.write(new byte[length]);
            }
        };
        var body = new KnownSizeAwsChunkedHttpBody(new S3RequestSigner("test", "test"), "us-east-1", 16,
            "application/octet-stream", "0".repeat(64), writer);
        var buffer = new ByteArrayOutputStream();
        body.write(buffer);

        assertThat((long) buffer.size()).isEqualTo(body.contentLength());
        assertThat(buffer.toString(StandardCharsets.US_ASCII))
            .containsPattern("\\r\\nx-amz-checksum-sha256:[A-Za-z0-9+/=]{44}\\r\\n"
                + "x-amz-trailer-signature:[0-9a-f]{64}\\r\\n\\r\\n\\z");
    }

    @Test
    void repeatedWriteProducesTheSameBody() throws IOException {
        var writer = new S3Client.ContentWriter() {
            @Override
            public long length() {
                return 17;
            }

            @Override
            public void write(OutputStream stream) throws IOException {
                stream.write(new byte[17]);
            }
        };
        var body = new KnownSizeAwsChunkedHttpBody(new S3RequestSigner("test", "test"), "us-east-1", 16,
            "application/octet-stream", "0".repeat(64), writer);
        var first = new ByteArrayOutputStream();
        body.write(first);
        var second = new ByteArrayOutputStream();
        body.write(second);

        assertThat(second.toByteArray()).isEqualTo(first.toByteArray());
        assertThat((long) second.size()).isEqualTo(body.contentLength());
    }
}
