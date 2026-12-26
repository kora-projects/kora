package io.koraframework.s3.client.kora.impl;

import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.SimpleHttpClientResponse;
import io.koraframework.s3.client.kora.S3ClientConfig;
import io.koraframework.s3.client.kora.S3Credentials;
import io.koraframework.s3.client.kora.model.request.DeleteObjectArgs;
import io.koraframework.s3.client.kora.telemetry.impl.NoopS3ClientTelemetry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KoraS3ClientDeleteObjectHeadersTest {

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
            return new SimpleHttpClientResponse(204);
        }, config, NoopS3ClientTelemetry.INSTANCE);
    }

    @Test
    void sendsBypassGovernanceRetention() throws Exception {
        client.deleteObject(CREDENTIALS, "bucket", "key", new DeleteObjectArgs().setBypassGovernanceRetention("true"));

        assertThat(sent.get().headers().getFirst("x-amz-bypass-governance-retention")).isEqualTo("true");
        assertThat(sent.get().headers().getFirst("x-amz-request-payer")).isNull();
        SigV4Verifier.assertSigned(sent.get(), "secret");
    }

    @Test
    void sendsBypassGovernanceRetentionWithRequestPayer() throws Exception {
        client.deleteObject(CREDENTIALS, "bucket", "key", new DeleteObjectArgs()
            .setBypassGovernanceRetention("true")
            .setRequestPayer("requester"));

        assertThat(sent.get().headers().getFirst("x-amz-bypass-governance-retention")).isEqualTo("true");
        assertThat(sent.get().headers().getFirst("x-amz-request-payer")).isEqualTo("requester");
        SigV4Verifier.assertSigned(sent.get(), "secret");
    }

    @Test
    void sendsRequestPayerWithoutBypassGovernanceRetention() throws Exception {
        client.deleteObject(CREDENTIALS, "bucket", "key", new DeleteObjectArgs().setRequestPayer("requester"));

        assertThat(sent.get().headers().getFirst("x-amz-request-payer")).isEqualTo("requester");
        assertThat(sent.get().headers().getFirst("x-amz-bypass-governance-retention")).isNull();
        SigV4Verifier.assertSigned(sent.get(), "secret");
    }
}
