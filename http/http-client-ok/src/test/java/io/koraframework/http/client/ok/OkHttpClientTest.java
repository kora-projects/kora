package io.koraframework.http.client.ok;

import io.koraframework.http.client.common.HttpClient;
import io.koraframework.http.client.common.HttpClientConfig;
import io.koraframework.http.client.common.HttpClientTest;
import io.koraframework.http.client.common.exception.HttpClientConnectionException;
import io.koraframework.http.client.common.exception.HttpClientTimeoutException;
import io.koraframework.http.client.common.request.HttpClientRequest;
import okhttp3.Headers;
import org.junit.jupiter.api.Test;

import java.net.SocketTimeoutException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OkHttpClientTest extends HttpClientTest {
    @Override
    protected HttpClient createClient(HttpClientConfig config) {
        return new OkHttpClient(new okhttp3.OkHttpClient.Builder()
            .connectTimeout(config.connectTimeout())
            .readTimeout(config.readTimeout())
            .build()
        );
    }

    @Test
    void readTimeoutIsTimeoutException() {
        var timeout = new SocketTimeoutException("Read timed out");
        var client = new OkHttpClient(new okhttp3.OkHttpClient.Builder()
            .addInterceptor(chain -> { throw timeout; })
            .build());
        var request = HttpClientRequest.get("http://localhost/").build();

        assertThatThrownBy(() -> client.execute(request).close())
            .isInstanceOf(HttpClientTimeoutException.class)
            .hasCause(timeout);
    }

    @Test
    void connectTimeoutIsConnectionException() {
        var request = HttpClientRequest.get("http://localhost/").build();
        for (var message : new String[]{"Connect timed out", "Connection timed out"}) {
            var timeout = new SocketTimeoutException(message);
            var client = new OkHttpClient(new okhttp3.OkHttpClient.Builder()
                .addInterceptor(chain -> { throw timeout; })
                .build());

            assertThatThrownBy(() -> client.execute(request).close())
                .as("connect timeout with message %s", message)
                .isInstanceOf(HttpClientConnectionException.class)
                .hasCause(timeout);
        }
    }

    @Test
    void headersSizeCountsDistinctNames() {
        var headers = new OkHttpHeaders(new Headers.Builder()
            .add("X-B", "1")
            .add("x-b", "2")
            .add("Content-Type", "text/plain")
            .build());

        assertThat(headers.getAll("X-B")).containsExactly("1", "2");
        assertThat(headers.size()).isEqualTo(2);
        assertThat(headers.names()).hasSize(2);
        assertThat(headers).extracting(Map.Entry::getKey).hasSize(2);
    }
}
