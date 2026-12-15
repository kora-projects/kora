package io.koraframework.http.client.annotation.processor;

import io.koraframework.config.annotation.processor.processor.ConfigParserAnnotationProcessor;
import org.junit.jupiter.api.Test;
import io.koraframework.common.annotation.Component;
import io.koraframework.http.client.common.request.HttpClientRequestMapper;
import io.koraframework.http.client.common.response.HttpClientResponseMapper;
import io.koraframework.logging.common.annotation.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

public class HttpClientCommonTest extends AbstractHttpClientTest {

    @Test
    public void testMethodAopAnnotationPreserved() {
        var mapper = mock(HttpClientResponseMapper.class);
        var client = compileClient(List.of(mapper), """
            import io.koraframework.common.annotation.Component;@Component
            @HttpClient
            public interface TestClient {
            
              @io.koraframework.logging.common.annotation.Log
              @HttpRoute(method = "POST", path = "/test")
              String request();
            }
            """);

        assertThat(Arrays.stream(client.objectClass.getAnnotations()).anyMatch(a -> a.annotationType().equals(Component.class))).isTrue();
        assertThat(client.objectClass.getDeclaredMethods()[0].getDeclaredAnnotation(Log.class)).isNotNull();
    }

    @Test
    public void testMethodArgumentsAnnotationPreserved() {
        var requestMapper = mock(HttpClientRequestMapper.class);
        var responseMapper = mock(HttpClientResponseMapper.class);
        var client = compileClient(List.of(requestMapper, responseMapper), """
            import io.koraframework.common.annotation.Component;@Component
            @HttpClient
            public interface TestClient {
            
              @HttpRoute(method = "POST", path = "/test")
              String request(@io.koraframework.logging.common.annotation.Log.off String arg);
            }
            """);

        assertThat(Arrays.stream(client.objectClass.getAnnotations()).anyMatch(a -> a.annotationType().equals(Component.class))).isTrue();
        assertThat(client.objectClass.getDeclaredMethods()[0].getParameters()[0].getDeclaredAnnotation(Log.off.class)).isNotNull();
    }

    @Test
    public void testDeprecatedMethodImplementedWithoutDeprecationWarnings() {
        compile(List.of(new HttpClientAnnotationProcessor(), new ConfigParserAnnotationProcessor()), """
            @HttpClient
            public interface TestClient {
              /** @deprecated use v2 */
              @Deprecated
              @HttpRoute(method = "GET", path = "/v1")
              void v1();

              @HttpRoute(method = "GET", path = "/v2")
              void v2();
            }
            """);
        compileResult.assertSuccess();

        assertThat(compileResult.diagnostic())
            .noneMatch(d -> d.getCode() != null && d.getCode().contains("deprecat"));
    }

    @Test
    public void testDeprecatedClientImplementedWithoutDeprecationWarnings() {
        compile(List.of(new HttpClientAnnotationProcessor(), new ConfigParserAnnotationProcessor()), """
            /** @deprecated legacy api */
            @Deprecated
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/v1")
              void v1();
            }
            """);
        compileResult.assertSuccess();

        assertThat(compileResult.diagnostic())
            .noneMatch(d -> d.getCode() != null && d.getCode().contains("deprecat"));
    }

    @Test
    public void testDeprecatedReturnTypeImplementedWithoutDeprecationWarnings() throws IOException {
        compile(List.of(new HttpClientAnnotationProcessor(), new ConfigParserAnnotationProcessor()), """
            @HttpClient
            public interface TestClient {
              @SuppressWarnings("deprecation")
              @Mapping(TestMapper.class)
              @HttpRoute(method = "GET", path = "/v1")
              LegacyDto v1();
            }
            """, """
            @Deprecated
            public record LegacyDto(String value) {}
            """, """
            @SuppressWarnings("deprecation")
            public final class TestMapper implements io.koraframework.http.client.common.response.HttpClientResponseMapper<LegacyDto> {
              public LegacyDto apply(HttpClientResponse rs) {
                  return new LegacyDto("x");
              }
            }
            """);
        compileResult.assertSuccess();

        assertThat(compileResult.diagnostic())
            .noneMatch(d -> d.getCode() != null && d.getCode().contains("deprecat"));
        assertThat(generatedClientSource()).contains("@SuppressWarnings(\"deprecation\")");
    }

    @Test
    public void testClientWithoutDeprecatedDoesNotSuppressDeprecation() throws IOException {
        compile(List.of(new HttpClientAnnotationProcessor(), new ConfigParserAnnotationProcessor()), """
            @HttpClient
            public interface TestClient {
              @HttpRoute(method = "GET", path = "/v1")
              void v1();
            }
            """);
        compileResult.assertSuccess();

        assertThat(generatedClientSource()).doesNotContain("deprecation");
    }

    private String generatedClientSource() throws IOException {
        return Files.readString(Paths.get(".", "build", "in-test-generated", "sources")
            .resolve(testPackage().replace('.', '/'))
            .resolve("$TestClient_ClientImpl.java"));
    }
}
