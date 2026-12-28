package io.koraframework.s3.client.kora.impl;

import io.koraframework.common.util.Size;
import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.SimpleHttpClientResponse;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.s3.client.kora.S3Client;
import io.koraframework.s3.client.kora.S3ClientConfig;
import io.koraframework.s3.client.kora.S3Credentials;
import io.koraframework.s3.client.kora.telemetry.impl.NoopS3ClientTelemetry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KoraS3ClientChunkedSignatureTest {

    private static final S3Credentials CREDENTIALS = S3Credentials.of("access", "secret");
    private static final byte[] CONTENT = "0123456789".getBytes(StandardCharsets.US_ASCII);
    private static final S3Client.ContentWriter WRITER = new S3Client.ContentWriter() {
        @Override
        public long length() {
            return CONTENT.length;
        }

        @Override
        public void write(OutputStream stream) throws IOException {
            stream.write(CONTENT);
        }
    };

    private final ByteArrayOutputStream sentBody = new ByteArrayOutputStream();
    private HttpClientRequest sent;
    private KoraS3Client client;

    @BeforeEach
    void setUp() {
        var config = mock(S3ClientConfig.class);
        when(config.endpoint()).thenReturn("http://localhost:9000");
        when(config.addressStyle()).thenReturn(S3ClientConfig.AddressStyle.PATH);
        when(config.region()).thenReturn("us-east-1");
        when(config.upload()).thenReturn(Mockito.mock());
        when(config.upload().chunkSize()).thenAnswer(_ -> {
            Thread.sleep(1_100);
            return Size.of(4, Size.Type.BYTES);
        });
        this.client = new KoraS3Client(request -> {
            this.sent = request;
            try {
                request.body().write(this.sentBody);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new SimpleHttpClientResponse(200, HttpHeaders.of("etag", "etag"));
        }, config, NoopS3ClientTelemetry.INSTANCE);
    }

    @Test
    void putObjectSignsChunksWithRequestDate() throws Exception {
        client.putObject(CREDENTIALS, "bucket", "key", WRITER);

        assertChunksSigned();
    }

    @Test
    void uploadPartSignsChunksWithRequestDate() throws Exception {
        client.uploadPart(CREDENTIALS, "bucket", "key", "uploadId", 1, WRITER);

        assertChunksSigned();
    }

    private void assertChunksSigned() throws GeneralSecurityException {
        var authorization = sent.headers().getFirst("authorization");
        var amzDate = sent.headers().getFirst("x-amz-date");
        var scope = authorization.replaceFirst(".*Credential=[^/]+/", "").replaceFirst(",.*", "");
        var signature = authorization.replaceFirst(".*Signature=", "");
        var body = sentBody.toString(StandardCharsets.ISO_8859_1);
        var content = new StringBuilder();
        var position = 0;
        while (true) {
            var headerEnd = body.indexOf("\r\n", position);
            var header = body.substring(position, headerEnd).split(";chunk-signature=");
            var size = Integer.parseInt(header[0], 16);
            var data = body.substring(headerEnd + 2, headerEnd + 2 + size);
            signature = sign(scope, String.join("\n", "AWS4-HMAC-SHA256-PAYLOAD", amzDate, scope, signature, sha256(""), sha256(data)));
            assertThat(header[1]).as("signature of chunk '%s'", data).isEqualTo(signature);
            content.append(data);
            position = headerEnd + 2 + size;
            if (size == 0) {
                break;
            }
            position += 2;
        }
        assertThat(content.toString().getBytes(StandardCharsets.ISO_8859_1)).isEqualTo(CONTENT);

        var trailer = body.substring(position).split("\r\n");
        signature = sign(scope, String.join("\n", "AWS4-HMAC-SHA256-TRAILER", amzDate, scope, signature, sha256(trailer[0] + "\n")));
        assertThat(trailer[1]).isEqualTo("x-amz-trailer-signature:" + signature);
    }

    private static String sha256(String data) throws GeneralSecurityException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.getBytes(StandardCharsets.ISO_8859_1)));
    }

    private static String sign(String scope, String stringToSign) throws GeneralSecurityException {
        var key = "AWS4secret".getBytes(StandardCharsets.US_ASCII);
        for (var part : scope.split("/")) {
            key = hmac(key, part);
        }
        return HexFormat.of().formatHex(hmac(key, stringToSign));
    }

    private static byte[] hmac(byte[] key, String data) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.US_ASCII));
    }
}
