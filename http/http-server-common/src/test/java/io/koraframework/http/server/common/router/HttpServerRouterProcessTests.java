package io.koraframework.http.server.common.router;

import io.koraframework.application.graph.All;
import io.koraframework.common.util.Size;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.body.HttpBodyInput;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.http.server.common.$HttpServerConfig_ConfigValueMapper.HttpServerConfig_Impl;
import io.koraframework.http.server.common.HttpServerConfig;
import io.koraframework.http.server.common.request.HttpServerRequestHandler;
import io.koraframework.http.server.common.request.HttpServerRequestHandlerImpl;
import io.koraframework.http.server.common.response.HttpServerResponse;
import io.koraframework.http.server.common.response.HttpServerResponseException;
import io.koraframework.http.server.common.telemetry.*;
import io.koraframework.http.server.common.telemetry.impl.NoopHttpServerTelemetry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.when;

class HttpServerRouterProcessTests {

    static Stream<Arguments> dataWhenDefault() {
        return Stream.of(
            Arguments.of("POST", "/foo/bar", "/foo/bar", 200, 200),
            Arguments.of("POST", "/foo/bar", "/baz/foo", 200, 404),
            Arguments.of("POST", "/foo/bar", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/bar/", "/foo/bar/", 200, 200),
            Arguments.of("POST", "/foo/bar/", "/foo/bar", 200, 404),
            Arguments.of("POST", "/foo/bar/", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/bar", "/foo/bar/", 200, 404),
            Arguments.of("POST", "/foo/bar", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/bar/{baz}", "/foo/bar", 200, 404),
            Arguments.of("POST", "/foo/bar/{baz}", "/foo/bar/", 200, 404),
            Arguments.of("POST", "/foo/bar/{baz}", "/foo/bar/baz", 200, 200),
            Arguments.of("POST", "/foo/bar/{baz}/", "/foo/bar/baz/", 200, 200),
            Arguments.of("POST", "/foo/bar/{baz}/", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/bar/{baz}", "/foo/bar/baz/", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/bar/baz", 200, 200),
            Arguments.of("POST", "/foo/{bar}/baz/", "/foo/bar/baz/", 200, 200),
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/bar/baz/", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz/", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz/", "/foo/bar/baz/baz", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/bar/baz/baz", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz/baz", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz/baz", "/foo/bar/baz/", 200, 404),
            Arguments.of("POST", "/foo/{bar}", "/foo/b%20ar", 200, 200), // %20 - пробел
            Arguments.of("POST", "/foo/{bar}", "/foo/b%3Far", 200, 200), // %3F - ?
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/b%20ar/baz", 200, 200), // %20 - пробел
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/b%3Far/baz", 200, 200) // %3F - ?
        );
    }

    @ParameterizedTest
    @MethodSource("dataWhenDefault")
    void processRequestWhenDefault(String method, String route, String path, int responseCode, int expectedCode) throws Exception {
        // given
        var handlers = List.of(handler(method, route));
        var telemetry = NoopHttpServerTelemetry.INSTANCE;
        var telemetryFactory = Mockito.mock(HttpServerTelemetryFactory.class);
        when(telemetryFactory.get(anyString(), anyInt(), any())).thenReturn(telemetry);
        var config = config(false);
        var handler = new HttpServerRouter(handlers, All.of(), config);

        // when
        var request = new UnroutedHttpRequestImpl(method, path, "foo", "http", HttpHeaders.of(), Map.of(), HttpBody.empty());

        // then
        var routedRq = handler.route(request);
        var rs = routedRq.proceed(routedRq.routedRequest());
        assertThat(rs.code()).isEqualTo(expectedCode);
    }

    static Stream<Arguments> dataWhenIgnoreTrailingSlash() {
        return Stream.of(
            Arguments.of("POST", "/foo/bar", "/baz/foo", 200, 404),
            Arguments.of("POST", "/foo/bar", "/foo/bar", 200, 200),
            Arguments.of("POST", "/foo/bar", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/bar/", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/bar/", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/bar/", "/foo/bar/", 200, 200),
            Arguments.of("POST", "/foo/bar/", "/foo/bar", 200, 200),
            Arguments.of("POST", "/foo/bar", "/foo/bar/", 200, 200),
            Arguments.of("POST", "/foo/bar/{baz}", "/foo/bar", 200, 404),
            Arguments.of("POST", "/foo/bar/{baz}", "/foo/bar/", 200, 404),
            Arguments.of("POST", "/foo/bar/{baz}", "/foo/bar/baz", 200, 200),
            Arguments.of("POST", "/foo/bar/{baz}/", "/foo/bar/baz/", 200, 200),
            Arguments.of("POST", "/foo/bar/{baz}/", "/foo/bar/baz", 200, 200),
            Arguments.of("POST", "/foo/bar/{baz}", "/foo/bar/baz/", 200, 200),
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/bar/baz", 200, 200),
            Arguments.of("POST", "/foo/{bar}/baz/", "/foo/bar/baz/", 200, 200),
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/bar/baz/", 200, 200),
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/bar/baz/", 200, 200),
            Arguments.of("POST", "/foo/{bar}/baz/", "/foo/bar/baz", 200, 200),
            Arguments.of("POST", "/foo/{bar}/baz/", "/foo/bar/baz/baz", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz", "/foo/bar/baz/baz", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz/baz", "/foo/bar/baz", 200, 404),
            Arguments.of("POST", "/foo/{bar}/baz/baz", "/foo/bar/baz/", 200, 404)
        );
    }

    @ParameterizedTest
    @MethodSource("dataWhenIgnoreTrailingSlash")
    void processRequestWhenIgnoreTrailingSlash(String method, String route, String path, int responseCode, int expectedCode) throws Exception {
        // given
        var handlers = List.of(handler(method, route));
        var telemetry = NoopHttpServerTelemetry.INSTANCE;
        var telemetryFactory = Mockito.mock(HttpServerTelemetryFactory.class);
        when(telemetryFactory.get(anyString(), anyInt(), any())).thenReturn(telemetry);
        var config = config(true);
        var handler = new HttpServerRouter(handlers, All.of(), config);

        // when
        var request = new UnroutedHttpRequestImpl(method, path, "foo", "http", HttpHeaders.of(), Map.of(), HttpBody.empty());

        // then
        var routedRq = handler.route(request);
        var rs = routedRq.proceed(routedRq.routedRequest());
        assertThat(rs.code()).isEqualTo(expectedCode);
    }

    @Test
    void testWildcard() throws Exception {
        var handlers = All.of(
            handler("GET", "/baz"),
            handler("POST", "/*")
        );
        var config = config(false);
        var telemetryFactory = Mockito.mock(HttpServerTelemetryFactory.class);
        when(telemetryFactory.get(anyString(), anyInt(), any())).thenReturn(NoopHttpServerTelemetry.INSTANCE);
        var handler = new HttpServerRouter(handlers, All.of(), config);

        var request = new UnroutedHttpRequestImpl("POST", "/baz", "test", "http", HttpHeaders.of(), Map.of(), HttpBody.empty());
        var routedRq = handler.route(request);
        var rs = routedRq.proceed(routedRq.routedRequest());
        assertThat(rs.code()).isEqualTo(200);
    }

    @Test
    void returnsAllAllowedMethods() {
        var handlers = All.of(
            handler("GET", "/foo"),
            handler("POST", "/foo")
        );
        var handler = new HttpServerRouter(handlers, All.of(), config(false));

        var request = new UnroutedHttpRequestImpl("PUT", "/foo", "test", "http", HttpHeaders.of(), Map.of(), HttpBody.empty());
        var routedRq = handler.route(request);

        assertThatThrownBy(() -> routedRq.proceed(routedRq.routedRequest()))
            .isInstanceOfSatisfying(HttpServerResponseException.class, e -> {
                assertThat(e.code()).isEqualTo(405);
                assertThat(e.headers().getFirst("allow")).isEqualTo("GET, POST");
            });
    }

    @Test
    void rootRouteWhenIgnoreTrailingSlash() throws Exception {
        var handler = new HttpServerRouter(All.of(handler("GET", "/")), All.of(), config(true));

        var request = new UnroutedHttpRequestImpl("GET", "/", "test", "http", HttpHeaders.of(), Map.of(), HttpBody.empty());
        var routedRq = handler.route(request);
        var rs = routedRq.proceed(routedRq.routedRequest());
        assertThat(rs.code()).isEqualTo(200);
    }

    @ParameterizedTest
    @MethodSource("dataMethodNotAllowedWhenIgnoreTrailingSlash")
    void returnsMethodNotAllowedWhenIgnoreTrailingSlash(String route, String path) {
        var handler = new HttpServerRouter(All.of(handler("GET", route)), All.of(), config(true));

        var request = new UnroutedHttpRequestImpl("POST", path, "test", "http", HttpHeaders.of(), Map.of(), HttpBody.empty());
        var routedRq = handler.route(request);

        assertThatThrownBy(() -> routedRq.proceed(routedRq.routedRequest()))
            .isInstanceOfSatisfying(HttpServerResponseException.class, e -> {
                assertThat(e.code()).isEqualTo(405);
                assertThat(e.headers().getFirst("allow")).isEqualTo("GET");
            });
    }

    static Stream<Arguments> dataMethodNotAllowedWhenIgnoreTrailingSlash() {
        return Stream.of(
            Arguments.of("/users", "/users"),
            Arguments.of("/users", "/users/"),
            Arguments.of("/users/", "/users"),
            Arguments.of("/users/", "/users/"),
            Arguments.of("/x/{a}", "/x/1"),
            Arguments.of("/x/{a}", "/x/1/")
        );
    }

    @Test
    void allowListsEveryMethodWhoseRouteMatchesThePath() {
        var handlers = All.of(
            handler("POST", "/x/static"),
            handler("GET", "/x/{id}")
        );
        var handler = new HttpServerRouter(handlers, All.of(), config(false));

        var get = handler.route(new UnroutedHttpRequestImpl("GET", "/x/static", "test", "http", HttpHeaders.of(), Map.of(), HttpBody.empty()));
        assertThat(get.routedRequest().pathTemplate()).isEqualTo("/x/{id}");

        var request = new UnroutedHttpRequestImpl("DELETE", "/x/static", "test", "http", HttpHeaders.of(), Map.of(), HttpBody.empty());
        var routedRq = handler.route(request);

        assertThatThrownBy(() -> routedRq.proceed(routedRq.routedRequest()))
            .isInstanceOfSatisfying(HttpServerResponseException.class, e -> {
                assertThat(e.code()).isEqualTo(405);
                assertThat(e.headers().getFirst("allow")).isEqualTo("GET, POST");
            });
    }

    private HttpServerConfig config(boolean ignoreTrailingSlash) {
        return new HttpServerConfig_Impl(
            8080,
            ignoreTrailingSlash,
            Duration.ofSeconds(1),
            Duration.ofSeconds(1),
            false,
            false,
            false,
            true,
            Duration.ofMillis(100),
            Size.ofBytesBinary(1024),
            new $HttpServerTelemetryConfig_ConfigValueMapper.HttpServerTelemetryConfig_Impl(
                new $HttpServerTelemetryConfig_HttpServerLoggingConfig_ConfigValueMapper.HttpServerLoggingConfig_Defaults(),
                new $HttpServerTelemetryConfig_HttpServerMetricsConfig_ConfigValueMapper.HttpServerMetricsConfig_Defaults(),
                new $HttpServerTelemetryConfig_HttpServerTracingConfig_ConfigValueMapper.HttpServerTracingConfig_Defaults()
            )
        );
    }

    private HttpServerRequestHandler handler(String method, String route) {
        return new HttpServerRequestHandlerImpl(method, route, (httpServerRequest) -> HttpServerResponse.of(200));
    }

    private record UnroutedHttpRequestImpl(
        String method,
        String path,
        String host,
        String scheme,
        HttpHeaders headers,
        Map<String, List<String>> queryParams,
        HttpBodyInput body
    ) implements UnroutedHttpRequest {
        @Override
        public long requestStartTimeInNanos() {
            return 0;
        }
    }
}
