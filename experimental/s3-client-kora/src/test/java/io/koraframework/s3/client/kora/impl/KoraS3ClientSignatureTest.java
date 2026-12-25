package io.koraframework.s3.client.kora.impl;

import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.SimpleHttpClientResponse;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.s3.client.kora.S3ClientConfig;
import io.koraframework.s3.client.kora.S3Credentials;
import io.koraframework.s3.client.kora.model.request.GetObjectArgs;
import io.koraframework.s3.client.kora.model.request.HeadObjectArgs;
import io.koraframework.s3.client.kora.model.request.ListMultipartUploadsArgs;
import io.koraframework.s3.client.kora.telemetry.impl.NoopS3ClientTelemetry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KoraS3ClientSignatureTest {

    private static final S3Credentials CREDENTIALS = S3Credentials.of("test", "test");
    private static final String VERSION_ID = "3/L4kq+rmSp";
    private static final String CONTENT_DISPOSITION = "attachment; filename=\"a.pdf\"";

    private final AtomicReference<HttpClientRequest> sent = new AtomicReference<>();
    private KoraS3Client client;

    @BeforeEach
    void setUp() {
        var config = mock(S3ClientConfig.class);
        when(config.endpoint()).thenReturn("http://localhost:9000");
        when(config.addressStyle()).thenReturn(S3ClientConfig.AddressStyle.PATH);
        when(config.region()).thenReturn("us-east-1");
        this.client = new KoraS3Client(request -> {
            sent.set(request);
            return new SimpleHttpClientResponse(200, HttpHeaders.of(), HttpBody.of("""
                <ListMultipartUploadsResult>
                  <Bucket>bucket</Bucket>
                  <Upload><Key>key</Key><UploadId>id</UploadId><Initiated>2026-01-01T00:00:00.000Z</Initiated></Upload>
                </ListMultipartUploadsResult>""".getBytes(StandardCharsets.UTF_8)));
        }, config, NoopS3ClientTelemetry.INSTANCE);
    }

    @Test
    void getObjectSignsQueryOfSentUrl() {
        client.getObject(CREDENTIALS, "bucket", "key", new GetObjectArgs().setVersionId(VERSION_ID).setResponseContentDisposition(CONTENT_DISPOSITION), true);

        assertSentUrlIsSigned();
    }

    @Test
    void headObjectSignsQueryOfSentUrl() {
        client.headObject(CREDENTIALS, "bucket", "key", new HeadObjectArgs().setVersionId(VERSION_ID).setResponseContentDisposition(CONTENT_DISPOSITION), true);

        assertSentUrlIsSigned();
    }

    @Test
    void listMultipartUploadsSignsQueryOfSentUrl() {
        client.listMultipartUploads(CREDENTIALS, "bucket", new ListMultipartUploadsArgs()
            .setDelimiter("/")
            .setKeyMarker("dir/a b+c")
            .setMaxUploads(10)
            .setPrefix("dir/")
            .setUploadIdMarker("id+1"));

        assertSentUrlIsSigned();
    }

    @Test
    void listMultipartUploadsSignsHeadersFromArgs() {
        client.listMultipartUploads(CREDENTIALS, "bucket", new ListMultipartUploadsArgs().setRequestPayer("requester"));

        assertThat(sent.get().headers().getFirst("x-amz-request-payer")).isEqualTo("requester");
        assertThat(sent.get().headers().getFirst("authorization"))
            .contains("SignedHeaders=host;x-amz-content-sha256;x-amz-date;x-amz-request-payer,");
        assertSentUrlIsSigned();
    }

    private void assertSentUrlIsSigned() {
        var request = sent.get();
        var authorization = request.headers().getFirst("authorization");
        var signedHeaders = authorization.replaceFirst(".*SignedHeaders=", "").replaceFirst(",.*", "");
        var canonicalQuery = Arrays.stream(request.uri().getRawQuery().split("&")).sorted().collect(Collectors.joining("&"));
        var canonicalHeaders = Arrays.stream(signedHeaders.split(";"))
            .map(header -> header + ":" + request.headers().getFirst(header) + "\n")
            .collect(Collectors.joining());
        var canonicalRequest = String.join("\n",
            request.method(), request.uri().getRawPath(), canonicalQuery, canonicalHeaders, signedHeaders, request.headers().getFirst("x-amz-content-sha256"));
        var amzDate = request.headers().getFirst("x-amz-date");
        var signerDate = amzDate.substring(0, 8);
        var stringToSign = String.join("\n",
            "AWS4-HMAC-SHA256", amzDate, signerDate + "/us-east-1/s3/aws4_request", DigestUtils.sha256(canonicalRequest).hex());

        assertThat(authorization).endsWith("Signature=" + new S3RequestSigner("test", "test").awsSign("us-east-1", signerDate, stringToSign));
    }
}
