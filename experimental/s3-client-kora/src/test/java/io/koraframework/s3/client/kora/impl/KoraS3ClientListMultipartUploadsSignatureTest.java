package io.koraframework.s3.client.kora.impl;

import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.SimpleHttpClientResponse;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.s3.client.kora.S3ClientConfig;
import io.koraframework.s3.client.kora.S3Credentials;
import io.koraframework.s3.client.kora.model.request.ListMultipartUploadsArgs;
import io.koraframework.s3.client.kora.telemetry.impl.NoopS3ClientTelemetry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KoraS3ClientListMultipartUploadsSignatureTest {

    private static final S3Credentials CREDENTIALS = S3Credentials.of("access", "secret");

    private final AtomicReference<HttpClientRequest> sent = new AtomicReference<>();
    private KoraS3Client client;

    @BeforeEach
    void setUp() {
        var config = mock(S3ClientConfig.class);
        when(config.endpoint()).thenReturn("http://localhost:9000");
        when(config.addressStyle()).thenReturn(S3ClientConfig.AddressStyle.PATH);
        when(config.region()).thenReturn("us-east-1");
        this.client = new KoraS3Client(request -> {
            this.sent.set(request);
            var xml = "<ListMultipartUploadsResult><Bucket>bucket</Bucket></ListMultipartUploadsResult>";
            return new SimpleHttpClientResponse(200, HttpHeaders.of(), HttpBody.of(xml.getBytes(StandardCharsets.UTF_8)));
        }, config, NoopS3ClientTelemetry.INSTANCE);
    }

    @Test
    void signsPlainQueryParameters() throws Exception {
        client.listMultipartUploads(CREDENTIALS, "bucket", new ListMultipartUploadsArgs()
            .setKeyMarker("key")
            .setMaxUploads(10)
            .setPrefix("prefix")
            .setUploadIdMarker("id"));

        SigV4Verifier.assertSigned(sent.get(), "secret");
        assertThat(sent.get().uri().getRawQuery())
            .isEqualTo("uploads=true&key-marker=key&max-uploads=10&prefix=prefix&upload-id-marker=id");
    }

    @Test
    void signsQueryParametersWithReservedCharacters() throws Exception {
        client.listMultipartUploads(CREDENTIALS, "bucket", new ListMultipartUploadsArgs()
            .setDelimiter("/")
            .setKeyMarker("dir/a b+c&d")
            .setPrefix("dir/ключ")
            .setUploadIdMarker("id+1/2="));

        SigV4Verifier.assertSigned(sent.get(), "secret");
        assertThat(sent.get().uri().getRawQuery())
            .isEqualTo("uploads=true&delimiter=%2F&key-marker=dir%2Fa%20b%2Bc%26d&prefix=dir%2F%D0%BA%D0%BB%D1%8E%D1%87&upload-id-marker=id%2B1%2F2%3D");
    }

    @Test
    void signsHeadersFromArgs() throws Exception {
        client.listMultipartUploads(CREDENTIALS, "bucket", new ListMultipartUploadsArgs()
            .setRequestPayer("requester")
            .setExpectedBucketOwner("123456789012"));

        SigV4Verifier.assertSigned(sent.get(), "secret");
        assertThat(sent.get().headers().getFirst("x-amz-request-payer")).isEqualTo("requester");
        assertThat(sent.get().headers().getFirst("x-amz-expected-bucket-owner")).isEqualTo("123456789012");
    }
}
