package io.koraframework.s3.client.kora.impl;

import io.koraframework.http.client.common.HttpClient;
import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.SimpleHttpClientResponse;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.s3.client.kora.S3ClientConfig;
import io.koraframework.s3.client.kora.S3Credentials;
import io.koraframework.s3.client.kora.model.request.ListMultipartUploadsArgs;
import io.koraframework.s3.client.kora.telemetry.impl.NoopS3ClientTelemetry;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KoraS3ClientSignatureTest {

    @Test
    void listMultipartUploadsSignsHeadersFromArgs() {
        var sent = new AtomicReference<HttpClientRequest>();
        HttpClient httpClient = request -> {
            sent.set(request);
            return new SimpleHttpClientResponse(200, HttpHeaders.of(), HttpBody.of("""
                <ListMultipartUploadsResult>
                  <Bucket>bucket</Bucket>
                  <Upload><Key>key</Key><UploadId>id</UploadId><Initiated>2026-01-01T00:00:00.000Z</Initiated></Upload>
                </ListMultipartUploadsResult>""".getBytes()));
        };
        var config = mock(S3ClientConfig.class);
        when(config.endpoint()).thenReturn("http://localhost:9000");
        when(config.addressStyle()).thenReturn(S3ClientConfig.AddressStyle.PATH);
        when(config.region()).thenReturn("us-east-1");
        var client = new KoraS3Client(httpClient, config, NoopS3ClientTelemetry.INSTANCE);

        client.listMultipartUploads(S3Credentials.of("test", "test"), "bucket", new ListMultipartUploadsArgs().setRequestPayer("requester"));

        assertThat(sent.get().headers().getFirst("x-amz-request-payer")).isEqualTo("requester");
        assertThat(sent.get().headers().getFirst("authorization"))
            .contains("SignedHeaders=host;x-amz-content-sha256;x-amz-date;x-amz-request-payer,");
    }
}
