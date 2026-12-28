package io.koraframework.s3.client.kora.impl;

import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.SimpleHttpClientResponse;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.s3.client.kora.S3Client;
import io.koraframework.s3.client.kora.S3ClientConfig;
import io.koraframework.s3.client.kora.S3Credentials;
import io.koraframework.s3.client.kora.model.request.DeleteObjectArgs;
import io.koraframework.s3.client.kora.model.request.ListPartsArgs;
import io.koraframework.s3.client.kora.telemetry.impl.NoopS3ClientTelemetry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KoraS3ClientIdentifierSignatureTest {

    private static final S3Credentials CREDENTIALS = S3Credentials.of("access", "secret");
    private static final String IDENTIFIER = "3/L4~kq+rmSp=";
    private static final String ENCODED_IDENTIFIER = "3%2FL4~kq%2BrmSp%3D";

    private final AtomicReference<HttpClientRequest> sent = new AtomicReference<>();
    private int responseCode = 200;
    private String responseBody = "";
    private KoraS3Client client;

    @BeforeEach
    void setUp() {
        var config = mock(S3ClientConfig.class);
        when(config.endpoint()).thenReturn("http://localhost:9000");
        when(config.addressStyle()).thenReturn(S3ClientConfig.AddressStyle.PATH);
        when(config.region()).thenReturn("us-east-1");
        when(config.upload()).thenReturn(Mockito.mock());
        when(config.upload().chunkSize()).thenCallRealMethod();
        this.client = new KoraS3Client(request -> {
            this.sent.set(request);
            writeBody(request);
            return new SimpleHttpClientResponse(this.responseCode, HttpHeaders.of("etag", "etag"), HttpBody.of(this.responseBody.getBytes(StandardCharsets.UTF_8)));
        }, config, NoopS3ClientTelemetry.INSTANCE);
    }

    @Test
    void deleteObjectSignsVersionId() throws Exception {
        this.responseCode = 204;
        client.deleteObject(CREDENTIALS, "bucket", "key", new DeleteObjectArgs().setVersionId(IDENTIFIER));

        assertSignedQuery("versionId=" + ENCODED_IDENTIFIER);
    }

    @Test
    void abortMultipartUploadSignsUploadId() throws Exception {
        this.responseCode = 204;
        client.abortMultipartUpload(CREDENTIALS, "bucket", "key", IDENTIFIER, null);

        assertSignedQuery("uploadId=" + ENCODED_IDENTIFIER);
    }

    @Test
    void completeMultipartUploadSignsUploadId() throws Exception {
        this.responseBody = "<CompleteMultipartUploadResult><ETag>etag</ETag></CompleteMultipartUploadResult>";
        client.completeMultipartUpload(CREDENTIALS, "bucket", "key", IDENTIFIER, List.of(), null);

        assertSignedQuery("uploadId=" + ENCODED_IDENTIFIER);
    }

    @Test
    void uploadPartSignsUploadId() throws Exception {
        client.uploadPart(CREDENTIALS, "bucket", "key", IDENTIFIER, 1, null, new byte[]{1, 2, 3}, 0, 3);

        assertSignedQuery("partNumber=1&uploadId=" + ENCODED_IDENTIFIER);
    }

    @Test
    void uploadPartWithContentWriterSignsUploadId() throws Exception {
        var writer = new S3Client.ContentWriter() {
            @Override
            public long length() {
                return 3;
            }

            @Override
            public void write(OutputStream stream) throws IOException {
                stream.write(new byte[]{1, 2, 3});
            }
        };
        client.uploadPart(CREDENTIALS, "bucket", "key", IDENTIFIER, 1, null, writer);

        assertSignedQuery("partNumber=1&uploadId=" + ENCODED_IDENTIFIER);
    }

    @Test
    void listPartsSignsUploadId() throws Exception {
        this.responseBody = "<ListPartsResult><UploadId>id</UploadId><IsTruncated>false</IsTruncated></ListPartsResult>";
        client.listParts(CREDENTIALS, "bucket", "key", IDENTIFIER, new ListPartsArgs().setMaxParts(10));

        assertSignedQuery("uploadId=" + ENCODED_IDENTIFIER + "&max-parts=10");
    }

    private static void writeBody(HttpClientRequest request) {
        try {
            request.body().write(OutputStream.nullOutputStream());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void assertSignedQuery(String expectedQuery) throws Exception {
        SigV4Verifier.assertSigned(sent.get(), "secret");
        assertThat(sent.get().uri().getRawQuery()).isEqualTo(expectedQuery);
    }
}
