package io.koraframework.http.server.annotation.processor;

import io.koraframework.annotation.processor.common.AbstractAnnotationProcessorTest;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.body.HttpBodyOutput;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.http.server.annotation.processor.server.HttpResponseAssert;
import io.koraframework.http.server.annotation.processor.server.TestHttpServerRequest;
import io.koraframework.http.server.common.request.HttpServerRequest;
import io.koraframework.http.server.common.response.HttpServerResponse;
import io.koraframework.http.server.common.request.HttpServerRequestHandler;
import io.koraframework.http.server.common.request.mapper.HttpServerRequestMapper;
import io.koraframework.http.server.common.response.mapper.HttpServerResponseMapper;
import io.koraframework.kora.app.annotation.processor.KoraAppProcessor;
import org.assertj.core.api.Assertions;
import org.intellij.lang.annotations.Language;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

public abstract class AbstractHttpControllerTest extends AbstractAnnotationProcessorTest {

    @Override
    protected String commonImports() {
        return super.commonImports() + """
            import io.koraframework.http.server.common.annotation.*;
            import io.koraframework.http.common.*;
            import io.koraframework.http.common.annotation.*;
            import io.koraframework.http.common.body.*;
            import io.koraframework.http.common.header.*;
            import io.koraframework.http.server.common.response.*;
            import io.koraframework.http.server.common.response.mapper.*;
            import io.koraframework.http.server.common.request.*;
            import io.koraframework.http.server.common.request.mapper.*;
            import io.koraframework.http.server.common.interceptor.*;
            import static io.koraframework.http.common.HttpMethod.GET;
            import java.util.concurrent.CompletionStage;
            import java.util.concurrent.CompletableFuture;
            import org.jspecify.annotations.Nullable;
            import java.util.Optional;
            import java.util.List;
            import java.util.Set;
            import java.util.UUID;
            import java.math.BigInteger;
            """;
    }

    protected static class HttpControllerModule {
        private final Object moduleObject;
        private final Object controller;
        private final Class<?> moduleInterface;

        protected HttpControllerModule(Object controller, Class<?> moduleInterface, Object moduleObject) {
            this.moduleObject = moduleObject;
            this.moduleInterface = moduleInterface;
            this.controller = controller;
        }

        public Method getHandlerMethod(String name) {
            for (var method : moduleInterface.getMethods()) {
                if (method.getName().equals(name)) {
                    return method;
                }
            }
            return null;
        }

        public HttpServerRequestHandler getHandler(String methodName, Object... args) {
            var fullArgs = new Object[args.length + 1];
            fullArgs[0] = this.controller;
            System.arraycopy(args, 0, fullArgs, 1, args.length);
            var method = Objects.requireNonNull(this.getHandlerMethod(methodName));

            try {
                return (HttpServerRequestHandler) method.invoke(this.moduleObject, fullArgs);
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new RuntimeException(e);
            }
        }
    }

    protected HttpControllerModule compile(@Language("java") String... sources) {
        var compileResult = compile(List.of(new HttpControllerProcessor(), new KoraAppProcessor()), sources);
        if (compileResult.isFailed()) {
            throw compileResult.compilationException();
        }

        Assertions.assertThat(compileResult.warnings()).hasSize(0);

        try {
            var moduleClass = compileResult.loadClass("ControllerModule");
            var controllerClass = compileResult.loadClass("Controller");
            var object = Proxy.newProxyInstance(compileResult.cl(), new Class<?>[]{moduleClass}, (proxy, method, args) -> MethodHandles.privateLookupIn(moduleClass, MethodHandles.lookup())
                .in(moduleClass)
                .unreflectSpecial(method, moduleClass)
                .bindTo(proxy)
                .invokeWithArguments(args));
            var controller = controllerClass.getConstructor().newInstance();
            return new HttpControllerModule(controller, moduleClass, object);
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException |
                 InvocationTargetException e) {
            throw new RuntimeException(e);
        }
    }


    protected static byte[] read(HttpBodyOutput body) {
        var baos = new ByteArrayOutputStream(Math.toIntExact(Math.max(body.contentLength(), 32)));
        try {
            body.write(baos);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return baos.toByteArray();
    }

    protected HttpServerResponseMapper<String> strResponseMapper() {
        return (request, result) -> HttpServerResponse.of(200, HttpBody.plaintext(result));
    }

    protected HttpServerRequestMapper<String> stringRequestMapper() {
        return request -> new String(request.body().asInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    protected HttpResponseAssert assertThat(HttpServerRequestHandler handler, String method, String relativeUrl) {
        return assertThat(handler, method, relativeUrl, "");
    }

    protected HttpResponseAssert assertThat(HttpServerRequestHandler handler, String method, String relativeUrl, String body) {
        return assertThat(handler, request(method, relativeUrl, body));
    }

    protected HttpResponseAssert assertThat(HttpServerRequestHandler handler, HttpServerRequest request) {
        try {
            return new HttpResponseAssert(handler.handle(request));
        } catch (Throwable e) {
            if (e instanceof HttpServerResponse rs) {
                return new HttpResponseAssert(rs);
            }
            if (e instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e);
        }
    }

    protected TestHttpServerRequest request(String method, String url, String body) {
        return TestHttpServerRequest.of(method, url, body, HttpHeaders.of());
    }

    protected TestHttpServerRequest request(String method, String url, String body, HttpHeaders headers) {
        return TestHttpServerRequest.of(method, url, body, headers);
    }

}
