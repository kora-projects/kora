package io.koraframework.s3.client.kora.impl;

import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.SimpleHttpClientResponse;
import io.koraframework.s3.client.kora.S3ClientConfig;
import io.koraframework.s3.client.kora.S3Credentials;
import io.koraframework.s3.client.kora.model.request.GetObjectArgs;
import io.koraframework.s3.client.kora.model.request.HeadObjectArgs;
import io.koraframework.s3.client.kora.telemetry.impl.NoopS3ClientTelemetry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KoraS3ClientGetHeadSignatureTest {

    private static final S3Credentials CREDENTIALS = S3Credentials.of("access", "secret");
    private static final String RESPONSE_OVERRIDES_QUERY = "response-cache-control=no-cache%2C%20max-age%3D0"
        + "&response-content-disposition=attachment%3B%20filename%3D%22a.pdf%22"
        + "&response-content-encoding=gzip%2C%20br"
        + "&response-content-language=en%2C%20ru"
        + "&response-content-type=text%2Fplain%3B%20charset%3Dutf-8"
        + "&response-expires=Thu%2C%2001%20Dec%202033%2016%3A00%3A00%20GMT";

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
            return new SimpleHttpClientResponse(200);
        }, config, NoopS3ClientTelemetry.INSTANCE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUpfdndhfd8438MNFDN93jdnJFkdmqnh893", "3/L4kqtJlcpXroDTDmJ+rmSpXd3dIbrHY"})
    void getObjectSignsVersionId(String versionId) throws Exception {
        client.getObject(CREDENTIALS, "bucket", "key", new GetObjectArgs().setPartNumber(1).setVersionId(versionId), true);

        SigV4Verifier.assertSigned(sent.get(), "secret");
        assertThat(sent.get().uri().getRawQuery()).isEqualTo("partNumber=1&versionId=" + S3RequestSigner.uriEncode(versionId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUpfdndhfd8438MNFDN93jdnJFkdmqnh893", "3/L4kqtJlcpXroDTDmJ+rmSpXd3dIbrHY"})
    void headObjectSignsVersionId(String versionId) throws Exception {
        client.headObject(CREDENTIALS, "bucket", "key", new HeadObjectArgs().setPartNumber(1).setVersionId(versionId), true);

        SigV4Verifier.assertSigned(sent.get(), "secret");
        assertThat(sent.get().uri().getRawQuery()).isEqualTo("partNumber=1&versionId=" + S3RequestSigner.uriEncode(versionId));
    }

    @Test
    void getObjectSignsResponseOverrides() throws Exception {
        client.getObject(CREDENTIALS, "bucket", "key", new GetObjectArgs()
            .setResponseCacheControl("no-cache, max-age=0")
            .setResponseContentDisposition("attachment; filename=\"a.pdf\"")
            .setResponseContentEncoding("gzip, br")
            .setResponseContentLanguage("en, ru")
            .setResponseContentType("text/plain; charset=utf-8")
            .setResponseExpires("Thu, 01 Dec 2033 16:00:00 GMT"), true);

        SigV4Verifier.assertSigned(sent.get(), "secret");
        assertThat(sent.get().uri().getRawQuery()).isEqualTo(RESPONSE_OVERRIDES_QUERY);
    }

    @Test
    void headObjectSignsResponseOverrides() throws Exception {
        client.headObject(CREDENTIALS, "bucket", "key", new HeadObjectArgs()
            .setResponseCacheControl("no-cache, max-age=0")
            .setResponseContentDisposition("attachment; filename=\"a.pdf\"")
            .setResponseContentEncoding("gzip, br")
            .setResponseContentLanguage("en, ru")
            .setResponseContentType("text/plain; charset=utf-8")
            .setResponseExpires("Thu, 01 Dec 2033 16:00:00 GMT"), true);

        SigV4Verifier.assertSigned(sent.get(), "secret");
        assertThat(sent.get().uri().getRawQuery()).isEqualTo(RESPONSE_OVERRIDES_QUERY);
    }
}
