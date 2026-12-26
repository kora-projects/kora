package io.koraframework.http.client.annotation.processor;

import io.koraframework.common.annotation.Component;
import io.koraframework.common.annotation.Tag;
import io.koraframework.common.Either;
import io.koraframework.http.client.common.exception.HttpClientDecoderException;
import io.koraframework.http.client.common.exception.HttpClientEncoderException;
import io.koraframework.http.client.common.exception.HttpClientException;
import io.koraframework.http.client.common.exception.HttpClientResponseException;
import io.koraframework.http.client.common.request.HttpClientParameterWriter;
import io.koraframework.http.client.common.request.mapper.HttpClientRequestMapper;
import io.koraframework.http.client.common.response.HttpClientResponse;
import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;
import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapperModule;
import io.koraframework.http.common.HttpResponseEntity;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.body.HttpBodyInput;
import io.koraframework.http.common.header.HttpHeaders;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class BlockingApiTest extends AbstractHttpClientTest {

    @Test
    public void testComponentAnnotationPreserved() {
        var client = compileClient(List.of(), """
            import io.koraframework.common.annotation.Component;@Component
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              void request();
            }
            """);

        Assertions.assertThat(Arrays.stream(client.objectClass.getAnnotations()).anyMatch(a -> a.annotationType().equals(Component.class))).isTrue();

        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(200));
        client.invoke("request");
    }

    @Test
    public void testBlockingVoid() {
        var client = compileClient(List.of(), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              void request();
            }
            """);

        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(200));
        client.invoke("request");

        reset(httpClient);
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(201));
        client.invoke("request");

        reset(httpClient);
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThatThrownBy(() -> client.invoke("request")).isInstanceOf(HttpClientResponseException.class);
    }

    @Test
    public void testBlockingNonVoid() throws IOException {
        var mapper = mock(HttpClientResponseMapper.class);
        compileClient(List.of(mapper), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              String request();
            }
            """);

        reset(httpClient, mapper);
        when(mapper.apply(any())).thenReturn("test");
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test");

        reset(httpClient, mapper);
        when(mapper.apply(any())).thenReturn("test");
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(201));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test");

        reset(httpClient, mapper);
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThatThrownBy(() -> client.invoke("request")).isInstanceOf(HttpClientResponseException.class);
        verify(mapper, never()).apply(any());
    }

    @Test
    public void testBlockingEitherMapsAllStatuses() throws IOException {
        var mapper = mock(HttpClientResponseMapper.class);
        compileClient(List.of(mapper), """
            import io.koraframework.common.Either;
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              Either<String, String> request();
            }
            """);

        reset(httpClient, mapper);
        when(mapper.apply(any())).thenReturn(Either.right("error"));
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThat(client.<Either<?, ?>>invoke("request")).isInstanceOf(Either.Right.class);
        verify(mapper).apply(any());
    }

    @Test
    public void testBlockingHttpResponseEntityEitherMapsAllStatuses() throws IOException {
        var mapper = mock(HttpClientResponseMapper.class);
        compileClient(List.of(mapper), """
            import io.koraframework.common.Either;
            import io.koraframework.http.common.HttpResponseEntity;
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              HttpResponseEntity<Either<String, String>> request();
            }
            """);

        reset(httpClient, mapper);
        when(mapper.apply(any())).thenReturn(HttpResponseEntity.of(500, io.koraframework.http.common.header.HttpHeaders.of(), Either.right("error")));
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThat(client.<HttpResponseEntity<?>>invoke("request").body()).isInstanceOf(Either.Right.class);
        verify(mapper).apply(any());
    }

    @Test
    public void testBlockingEitherJsonTagsCompile() {
        var mapper1 = mock(HttpClientResponseMapper.class);
        var mapper2 = mock(HttpClientResponseMapper.class);
        compileClient(List.of(mapper1, mapper2), """
            import io.koraframework.common.Either;
            import io.koraframework.json.common.annotation.Json;
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/top")
              @Json Either<String, String> top();
              @HttpRoute(method = "GET", path = "/nested")
              Either<@Json String, @Json String> nested();
            }
            """);
    }

    @Test
    public void testBlockingHttpResponseEntityEitherJsonTagsCompile() {
        var mapper1 = mock(HttpClientResponseMapper.class);
        var mapper2 = mock(HttpClientResponseMapper.class);
        compileClient(List.of(mapper1, mapper2), """
            import io.koraframework.common.Either;
            import io.koraframework.http.common.HttpResponseEntity;
            import io.koraframework.json.common.annotation.Json;
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/top")
              @Json HttpResponseEntity<Either<String, String>> top();
              @HttpRoute(method = "GET", path = "/nested")
              HttpResponseEntity<Either<@Json String, @Json String>> nested();
            }
            """);
    }

    @Test
    public void testBlockingCustomFinalMapper() {
        compileClient(List.of(), """
            @HttpClient
            public interface TestClient {
              @Mapping(TestMapper.class)
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public final class TestMapper implements HttpClientResponseMapper<String> {
              public String apply(HttpClientResponse rs) {
                  return "test-string-from-mapper";
              }
            }
            """);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test-string-from-mapper");

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test-string-from-mapper");
    }

    @Test
    public void testBlockingCustomMapper() {
        compileClient(List.of(newGeneratedObject("TestMapper")), """
            @HttpClient
            public interface TestClient {
              @Mapping(TestMapper.class)
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public class TestMapper implements HttpClientResponseMapper<String> {
              public String apply(HttpClientResponse rs) {
                  return "test-string-from-mapper";
              }
            }
            """);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test-string-from-mapper");

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test-string-from-mapper");
    }

    @Test
    public void testBlockingCustomMapperFromAbstract() {
        compileClient(List.of(newGeneratedObject("TestMapper")), """
            @HttpClient
            public interface TestClient {
              @Mapping(TestMapper.class)
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """, """
            public class TestMapper extends AbstractTestMapper {
              public String apply(HttpClientResponse rs) {
                  return "test-string-from-mapper";
              }
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public abstract class AbstractTestMapper implements HttpClientResponseMapper<String> {
            }
            """);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test-string-from-mapper");

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test-string-from-mapper");
    }

    @Test
    public void testBlockingCustomMapperTag() {
        compileClient(List.of(newGeneratedObject("TestMapper")), """
            @HttpClient
            public interface TestClient {
              @io.koraframework.common.annotation.Tag(TestMapper.class)
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public class TestMapper implements HttpClientResponseMapper<String> {
              public String apply(HttpClientResponse rs) {
                  return "test-string-from-mapper";
              }
            }
            """);

        assertThat(client.objectClass.getConstructors()[0].getParameters()[3].getAnnotation(Tag.class))
            .isNotNull();


        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThat(client.<String>invoke("request"))
            .isEqualTo("test-string-from-mapper");

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThatThrownBy(() -> client.<String>invoke("request"))
            .isInstanceOf(HttpClientException.class);
    }

    @Test
    public void testBlockingFinalCodeMapper() {
        compileClient(List.of(), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 201, mapper = TestMapper.class)
              @HttpRoute(method = "GET", path = "/test")
              String test();
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public final class TestMapper implements HttpClientResponseMapper<String> {
              public String apply(HttpClientResponse rs) {
                  return "test-string-from-mapper";
              }
            }
            """);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(201));
        assertThat(client.<String>invoke("test"))
            .isEqualTo("test-string-from-mapper");

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThatThrownBy(() -> client.invoke("test")).isInstanceOf(HttpClientResponseException.class);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThatThrownBy(() -> client.invoke("test")).isInstanceOf(HttpClientResponseException.class);
    }

    @Test
    public void testBlockingCodeMapper() {
        compileClient(List.of(newGeneratedObject("TestMapper")), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 201, mapper = TestMapper.class)
              @HttpRoute(method = "GET", path = "/test")
              String test();
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public class TestMapper implements HttpClientResponseMapper<String> {
              public String apply(HttpClientResponse rs) {
                  return "test-string-from-mapper";
              }
            }
            """);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(201));
        assertThat(client.<String>invoke("test"))
            .isEqualTo("test-string-from-mapper");

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThatThrownBy(() -> client.invoke("test")).isInstanceOf(HttpClientResponseException.class);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(500));
        assertThatThrownBy(() -> client.invoke("test")).isInstanceOf(HttpClientResponseException.class);
    }

    @Test
    public void testCodeMapperByType() {
        compileClient(List.of(newGeneratedObject("Test200Mapper"), newGeneratedObject("Test500Mapper")), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 200, type = TestResponse.Rs200.class)
              @ResponseCodeMapper(code = 500, type = TestResponse.Rs500.class)
              @HttpRoute(method = "GET", path = "/test")
              TestResponse test();
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public class Test200Mapper implements HttpClientResponseMapper<TestResponse.Rs200> {
              public TestResponse.Rs200 apply(HttpClientResponse rs) {
                  return new TestResponse.Rs200();
              }
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public class Test500Mapper implements HttpClientResponseMapper<TestResponse.Rs500> {
              public TestResponse.Rs500 apply(HttpClientResponse rs) {
                  return new TestResponse.Rs500();
              }
            }
            """, """
            public sealed interface TestResponse {
              record Rs200() implements TestResponse {}
              record Rs500() implements TestResponse {}
            }
            """);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(500));
        var result = client.invoke("test");
        assertThat(result).isEqualTo(newObject("TestResponse$Rs500"));

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        result = client.invoke("test");
        assertThat(result).isEqualTo(newObject("TestResponse$Rs200"));

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(201));
        assertThatThrownBy(() -> client.invoke("test")).isInstanceOf(HttpClientResponseException.class);
    }

    @Test
    public void testCodeMapperNoType() {
        compileClient(List.of(newGeneratedObject("TestMapper")), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 200)
              @ResponseCodeMapper(code = 500)
              @HttpRoute(method = "GET", path = "/test")
              TestResponse test();
            }
            """, """
            import io.koraframework.http.client.common.response.mapper.HttpClientResponseMapper;public class TestMapper implements HttpClientResponseMapper<TestResponse> {
              public TestResponse apply(HttpClientResponse rs) {
                  return rs.code() == 200 ? new TestResponse.Rs200() : new TestResponse.Rs500();
              }
            }
            """, """
            public sealed interface TestResponse {
              record Rs200() implements TestResponse {}
              record Rs500() implements TestResponse {}
            }
            """);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(500));
        var result = client.invoke("test");
        assertThat(result).isEqualTo(newObject("TestResponse$Rs500"));

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        result = client.invoke("test");
        assertThat(result).isEqualTo(newObject("TestResponse$Rs200"));

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(201));
        assertThatThrownBy(() -> client.invoke("test")).isInstanceOf(HttpClientResponseException.class);
    }

    @Test
    public void testCodeMapperNoTypeVoid() {
        compileClient(List.of((HttpClientResponseMapper<Void>) rs -> null), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 202)
              @HttpRoute(method = "GET", path = "/test")
              void test();
            }
            """);

        reset(httpClient);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(202));
        var result = client.invoke("test");
        assertThat(result).isEqualTo(null);
    }

    @Test
    public void testBlockingRequestBody() throws Exception {
        var mockMapper = Mockito.mock(HttpClientRequestMapper.class);
        var client = compileClient(List.of(mockMapper), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              void request(String body);
            }
            """);

        when(mockMapper.apply(any())).thenAnswer(invocation -> HttpBody.plaintext("test-value"));
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(200));
        client.invoke("request", "test-value");
        verify(mockMapper).apply(eq("test-value"));

        reset(httpClient, mockMapper);
        when(mockMapper.apply(any()))
            .thenThrow(RuntimeException.class);
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThatThrownBy(() -> client.invoke("request", "test-value")).isInstanceOf(HttpClientEncoderException.class);
        verify(mockMapper).apply(eq("test-value"));
    }

    @Test
    public void testBlockingPrimitiveRequestBody() throws Exception {
        var mockMapper = Mockito.mock(HttpClientRequestMapper.class);
        var client = compileClient(List.of(mockMapper), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "POST", path = "/test")
              void request(int body);
            }
            """);

        when(mockMapper.apply(any())).thenAnswer(invocation -> HttpBody.plaintext("42"));
        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(200));
        client.invoke("request", 42);
        verify(mockMapper).apply(eq(42));
    }

    @Test
    public void testBlockingResponseBodyDecoderException() throws Exception {
        var mockMapper = Mockito.mock(HttpClientResponseMapper.class);
        var client = compileClient(List.of(mockMapper), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """);

        when(mockMapper.apply(any())).thenReturn("test-value");
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThat(client.<String>invoke("request")).isEqualTo("test-value");

        reset(httpClient, mockMapper);
        when(mockMapper.apply(any())).thenThrow(RuntimeException.class);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThatThrownBy(() -> client.invoke("request")).isInstanceOf(HttpClientDecoderException.class);

        reset(httpClient, mockMapper);
        when(mockMapper.apply(any())).thenThrow(IOException.class);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThatThrownBy(() -> client.invoke("request")).isInstanceOf(HttpClientDecoderException.class);
    }

    @Test
    public void testBlockingCodeMapperDecoderException() throws Exception {
        var mockMapper = Mockito.mock(HttpClientResponseMapper.class);
        var client = compileClient(List.of(mockMapper), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 201)
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """);

        reset(httpClient, mockMapper);
        when(mockMapper.apply(any())).thenThrow(RuntimeException.class);
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(201));
        assertThatThrownBy(() -> client.invoke("request")).isInstanceOf(HttpClientDecoderException.class);
    }

    @Test
    public void testSuperinterfacesSupported() {
        var client = compileClient(List.of(), """
            @HttpClient
            public interface TestClient extends TestBase {
              @HttpRoute(method = "POST", path = "/test")
              void request();
            }
            """, """
            public interface TestBase {
              @HttpRoute(method = "POST", path = "/test1")
              void request1();
            }
            """);

        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(200));
        client.invoke("request");
        reset(httpClient);

        onRequest("POST", "http://test-url:8080/test1", rs -> rs.withCode(200));
        client.invoke("request1");
    }

    @Test
    public void testSuperOverridesInterfacesSupported() {
        var client = compileClient(List.of(), """
            @HttpClient
            public interface TestClient extends TestBase {
              @HttpRoute(method = "POST", path = "/test")
              void request();
              @Override
              @HttpRoute(method = "POST", path = "/test2")
              void request1();
            }
            """, """
            public interface TestBase {
              @HttpRoute(method = "POST", path = "/test1")
              void request1();
            }
            """);

        onRequest("POST", "http://test-url:8080/test", rs -> rs.withCode(200));
        client.invoke("request");
        reset(httpClient);

        onRequest("POST", "http://test-url:8080/test2", rs -> rs.withCode(200));
        client.invoke("request1");
    }

    @Test
    public void testHttpBodyInputTransfersResponse() throws IOException {
        var mappers = new HttpClientResponseMapperModule() {};
        var bodyMapper = mappers.httpClientResponseBodyInputMapper();
        var eitherMapper = mappers.httpClientEitherResponseMapper(bodyMapper, response -> "error");
        record Variant(String type, HttpClientResponseMapper<?> mapper) {}
        for (var variant : List.of(
            new Variant("HttpBodyInput", bodyMapper),
            new Variant("Either<HttpBodyInput, String>", eitherMapper),
            new Variant("HttpResponseEntity<Either<HttpBodyInput, String>>", mappers.httpClientResponseEntityResponseMapper(eitherMapper)))) {
            var client = compileClient(List.of(variant.mapper()), """
                import io.koraframework.common.Either;
                import io.koraframework.http.common.HttpResponseEntity;
                import io.koraframework.http.common.body.HttpBodyInput;
                @HttpClient
                public interface TestClient {
                  @HttpRoute(method = "GET", path = "/download")
                  %s download();
                }
                """.formatted(variant.type()));
            var payload = "file-content".getBytes();
            var response = mock(HttpClientResponse.class);
            when(response.code()).thenReturn(200);
            when(response.headers()).thenReturn(HttpHeaders.empty());
            when(response.body()).thenReturn(HttpBody.octetStream(payload));
            when(httpClient.execute(any())).thenReturn(response);
            var result = client.<Object>invoke("download");
            var value = result instanceof HttpResponseEntity<?> entity ? entity.body() : result;
            try (var body = (HttpBodyInput) (value instanceof Either.Left<?, ?> success ? success.value() : value)) {
                verify(response, never()).close();
                assertThat(body.contentType()).isEqualTo("application/octet-stream");
                assertThat(body.contentLength()).isEqualTo(payload.length);
                assertThat(body.asInputStream().readAllBytes()).isEqualTo(payload);
            }
            verify(response).close();
        }
    }

    @Test
    public void testBlockingInputStreamTransfersResponse() throws IOException {
        var mapper = new HttpClientResponseMapperModule() {}.httpClientResponseInputStreamMapper();
        var client = compileClient(List.of(mapper), """
            import java.io.InputStream;
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/download")
              InputStream download();
            }
            """);

        var body = HttpBody.octetStream("file-content".getBytes());
        var response = mock(HttpClientResponse.class);
        when(response.code()).thenReturn(200);
        when(response.headers()).thenReturn(HttpHeaders.of());
        when(response.body()).thenReturn(body);
        when(httpClient.execute(any())).thenReturn(response);
        try (var stream = client.<InputStream>invoke("download")) {
            verify(response, never()).close();
            assertThat(stream.readAllBytes()).isEqualTo("file-content".getBytes());
        }
        verify(response).close();

        reset(httpClient, response);
        when(response.code()).thenReturn(500);
        when(response.headers()).thenReturn(HttpHeaders.of());
        when(response.body()).thenReturn(HttpBody.plaintext("error"));
        when(httpClient.execute(any())).thenReturn(response);
        assertThatThrownBy(() -> client.invoke("download")).isInstanceOf(HttpClientResponseException.class);
        verify(response).close();
    }

    @Test
    public void testBlockingEntityInputStreamTransfersResponse() throws IOException {
        var module = new HttpClientResponseMapperModule() {};
        var mapper = module.httpClientResponseEntityResponseMapper(module.httpClientResponseInputStreamMapper());
        var client = compileClient(List.of(mapper), """
            import io.koraframework.http.common.HttpResponseEntity;
            import java.io.InputStream;
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/download")
              HttpResponseEntity<InputStream> download();
            }
            """);

        var response = mock(HttpClientResponse.class);
        when(response.code()).thenReturn(200);
        when(httpClient.execute(any())).thenReturn(response);
        var headers = HttpHeaders.of("content-type", "application/octet-stream");
        when(response.headers()).thenReturn(headers);
        when(response.body()).thenReturn(HttpBody.octetStream("file-content".getBytes()));
        var entity = client.<HttpResponseEntity<InputStream>>invoke("download");
        assertThat(entity.code()).isEqualTo(200);
        assertThat(entity.headers()).isSameAs(headers);
        try (var stream = entity.body()) {
            verify(response, never()).close();
            assertThat(stream.readAllBytes()).isEqualTo("file-content".getBytes());
        }
        verify(response).close();
    }

    @Test
    public void testBlockingCloseableMapperOwnsResponseOnSuccess() throws IOException {
        var mapper = mock(HttpClientResponseMapper.class);
        var client = compileClient(List.of(mapper), """
            import java.io.Closeable;
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/download")
              Closeable download();
            }
            """);

        var response = mock(HttpClientResponse.class);
        when(response.code()).thenReturn(200);
        when(httpClient.execute(any())).thenReturn(response);
        when(mapper.apply(any())).thenReturn(new ByteArrayInputStream("file-content".getBytes()) {
            @Override
            public void close() throws IOException {
                response.close();
            }
        });
        try (var resource = client.<Closeable>invoke("download")) {
            verify(response, never()).close();
            assertThat(((InputStream) resource).readAllBytes()).isEqualTo("file-content".getBytes());
        }
        verify(response).close();

        reset(mapper, response);
        when(response.code()).thenReturn(200);
        when(mapper.apply(any())).thenThrow(new IllegalStateException("decode failed"));
        assertThatThrownBy(() -> client.invoke("download")).isInstanceOf(HttpClientDecoderException.class);
        verify(response).close();
    }

    @Test
    public void testBlockingNotCloseableReturnClosesResponse() throws IOException {
        HttpClientResponseMapper<String> mapper = rs -> "result";
        var client = compileClient(List.of(mapper), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """);

        var response = mock(HttpClientResponse.class);
        when(response.code()).thenReturn(200);
        when(httpClient.execute(any())).thenReturn(response);
        assertThat(client.<String>invoke("request")).isEqualTo("result");
        verify(response).close();
    }

    @Test
    public void testBlockingCustomMapperHttpClientExceptionIsNotWrapped() {
        compileClient(List.of(), """
            @HttpClient
            public interface TestClient {
              @Mapping(TestMapper.class)
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """, """
            import io.koraframework.http.client.common.exception.HttpClientResponseException;
            public final class TestMapper implements HttpClientResponseMapper<String> {
              public String apply(HttpClientResponse rs) {
                  throw new HttpClientResponseException(rs.code(), rs.headers(), new byte[0]);
              }
            }
            """);

        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(400));
        assertThatThrownBy(() -> client.invoke("request")).isExactlyInstanceOf(HttpClientResponseException.class);
    }

    @Test
    public void testBlockingResponseMapperHttpClientExceptionIsNotWrapped() throws IOException {
        var mapper = mock(HttpClientResponseMapper.class);
        compileClient(List.of(mapper), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """);

        when(mapper.apply(any())).thenThrow(new HttpClientResponseException(200, HttpHeaders.of(), new byte[0]));
        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(200));
        assertThatThrownBy(() -> client.invoke("request")).isExactlyInstanceOf(HttpClientResponseException.class);
    }

    @Test
    public void testBlockingCodeMapperHttpClientExceptionIsNotWrapped() {
        compileClient(List.of(), """
            @HttpClient
            public interface TestClient {
              @ResponseCodeMapper(code = 400, mapper = TestMapper.class)
              @HttpRoute(method = "GET", path = "/test")
              String request();
            }
            """, """
            import io.koraframework.http.client.common.exception.HttpClientResponseException;
            public final class TestMapper implements HttpClientResponseMapper<String> {
              public String apply(HttpClientResponse rs) {
                  throw new HttpClientResponseException(rs.code(), rs.headers(), new byte[0]);
              }
            }
            """);

        onRequest("GET", "http://test-url:8080/test", rs -> rs.withCode(400));
        assertThatThrownBy(() -> client.invoke("request")).isExactlyInstanceOf(HttpClientResponseException.class);
    }

    @Test
    public void testClientSharesResponseMapperBetweenOperations() throws IOException {
        HttpClientResponseMapper<String> mapper = response -> "mapped";
        var client = compileClient(List.of(mapper), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/first")
              String first();

              @HttpRoute(method = "GET", path = "/second")
              String second();
            }
            """);

        onRequest("GET", "http://test-url:8080/first", rs -> rs.withCode(200));
        assertThat(client.<String>invoke("first")).isEqualTo("mapped");
        reset(httpClient);
        onRequest("GET", "http://test-url:8080/second", rs -> rs.withCode(200));
        assertThat(client.<String>invoke("second")).isEqualTo("mapped");
    }

    @Test
    public void testClientWithMoreDependenciesThanJvmConstructorParameterLimit() throws IOException {
        // 65 operations contribute 260 query writers and one shared response mapper
        var mapper = mock(HttpClientResponseMapper.class);
        when(mapper.apply(any())).thenReturn("test");
        var writer = (HttpClientParameterWriter<Object>) Object::toString;
        var methods = IntStream.range(0, 65)
            .mapToObj(i -> "  @HttpRoute(method = \"POST\", path = \"/test%d\")\n  String request%d(@Query(\"a\") java.util.UUID a, @Query(\"b\") java.util.UUID b, @Query(\"c\") java.util.UUID c, @Query(\"d\") java.util.UUID d);\n".formatted(i, i))
            .collect(Collectors.joining());
        GeneratedResultCallback<Object> dependencies0 = () -> newDependencies(0, mapper, writer);
        GeneratedResultCallback<Object> dependencies1 = () -> newDependencies(1, mapper, writer);

        var client = compileClient(List.of(dependencies0, dependencies1), "@HttpClient\npublic interface TestClient {\n" + methods + "}\n");

        assertThat(client.objectClass.getConstructors()[0].getParameterCount()).isEqualTo(5);
        var mapperParameters = Arrays.stream(client.objectClass.getDeclaredClasses())
            .flatMap(holder -> Arrays.stream(holder.getConstructors()[0].getParameterTypes()))
            .filter(type -> type == HttpClientResponseMapper.class)
            .count();
        assertThat(mapperParameters).isEqualTo(1);
        var id = new UUID(0, 1);
        var query = "?a=" + id + "&b=" + id + "&c=" + id + "&d=" + id;
        onRequest("POST", "http://test-url:8080/test0" + query, rs -> rs.withCode(200));
        assertThat(client.<String>invoke("request0", id, id, id, id)).isEqualTo("test");
        reset(httpClient);
        onRequest("POST", "http://test-url:8080/test64" + query, rs -> rs.withCode(200));
        assertThat(client.<String>invoke("request64", id, id, id, id)).isEqualTo("test");
    }

    private Object newDependencies(int index, HttpClientResponseMapper<?> mapper, HttpClientParameterWriter<?> writer) {
        try {
            var constructor = compileResult.loadClass("$TestClient_ClientImpl$Dependencies" + index).getConstructors()[0];
            var args = Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == HttpClientParameterWriter.class ? writer : mapper)
                .toArray();
            return constructor.newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
