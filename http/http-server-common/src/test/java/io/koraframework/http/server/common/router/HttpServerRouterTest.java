package io.koraframework.http.server.common.router;

import io.koraframework.http.server.common.request.HttpServerRequestHandler;
import io.koraframework.http.server.common.request.HttpServerRequestHandlerImpl;
import io.koraframework.http.server.common.response.HttpServerResponse;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

class HttpServerRouterTest {

    @Test
    void diffMethodSameRouteTemplateAndPathSuccess() {
        var handlers = List.of(
            handler("POST", "/foo/bar/{variable}/baz"),
            handler("GET", "/foo/bar/{otherVariable}/baz")
        );
        var handler = new HttpServerRouter(handlers, List.of(), false);
    }

    @Test
    void sameMethodSameRouteTemplateAndPathFail() {
        var handlers = List.of(
            handler("POST", "/foo/bar/{variable}/baz"),
            handler("POST", "/foo/bar/{otherVariable}/baz")
        );
        Assertions.assertThatThrownBy(() -> new HttpServerRouter(handlers, List.of(), false));
    }


    @Test
    void diffMethodSameRouteTemplateSuccess() {
        var handlers = List.of(
            handler("POST", "/foo/bar/{variable}"),
            handler("GET", "/foo/bar/{otherVariable}")
        );
        var handler = new HttpServerRouter(handlers, List.of(), false);
    }

    @Test
    void sameMethodSameRouteTemplateFail() {
        var handlers = List.of(
            handler("POST", "/foo/bar/{variable}"),
            handler("POST", "/foo/bar/{otherVariable}")
        );
        Assertions.assertThatThrownBy(() -> new HttpServerRouter(handlers, List.of(), false));
    }

    @Test
    void sameMethodSameRouteTemplateTrailingSlashSuccess() {
        var handlers = List.of(
            handler("POST", "/foo/bar/{variable}"),
            handler("POST", "/foo/bar/{otherVariable}/")
        );
        var handler = new HttpServerRouter(handlers, List.of(), false);
    }

    @Test
    void sameMethodSameRouteTemplateTrailingSlashWhenIgnoreTrailingSlashFail() {
        var handlers = List.of(
            handler("POST", "/foo/bar/{variable}"),
            handler("POST", "/foo/bar/{otherVariable}/")
        );
        Assertions.assertThatThrownBy(() -> new HttpServerRouter(handlers, List.of(), true));
    }

    @Test
    void sameMethodSameRouteTemplateButTrailingSlashSuccess() {
        var handlers = List.of(
            handler("POST", "/foo/bar/{variable}/baz/"),
            handler("POST", "/foo/bar/{otherVariable}/baz")
        );
        var handler = new HttpServerRouter(handlers, List.of(), false);
    }

    @Test
    void sameMethodSameRouteTemplateButTrailingSlashWhenIgnoreTrailingSlashFail() {
        var handlers = List.of(
            handler("POST", "/foo/bar/{variable}/baz/"),
            handler("POST", "/foo/bar/{otherVariable}/baz")
        );
        Assertions.assertThatThrownBy(() -> new HttpServerRouter(handlers, List.of(), true));
    }

    @Test
    void diffMethodSameRouteSuccess() {
        var handlers = List.of(
            handler("POST", "/foo/bar"),
            handler("GET", "/foo/bar")
        );
        var handler = new HttpServerRouter(handlers, List.of(), false);
    }

    @Test
    void sameMethodSameRouteFail() {
        var handlers = List.of(
            handler("POST", "/foo/bar"),
            handler("POST", "/foo/bar")
        );
        Assertions.assertThatThrownBy(() -> new HttpServerRouter(handlers, List.of(), false));
    }

    @Test
    void sameMethodSameRouteTrailingSlashSuccess() {
        // given
        var handlers = List.of(
            handler("POST", "/foo/bar"),
            handler("POST", "/foo/bar/")
        );
        var handler = new HttpServerRouter(handlers, List.of(), false);
    }

    @Test
    void sameMethodSameRouteTrailingSlashWhenIgnoreTrailingSlashFail() {
        // given
        var handlers = List.of(
            handler("POST", "/foo/bar"),
            handler("POST", "/foo/bar/")
        );
        Assertions.assertThatThrownBy(() -> new HttpServerRouter(handlers, List.of(), true));
    }

    private HttpServerRequestHandler handler(String method, String route) {
        return new HttpServerRequestHandlerImpl(method, route, (httpServerRequest) -> HttpServerResponse.of(200));
    }
}
