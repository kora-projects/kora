package io.koraframework.http.client.common;


import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import io.koraframework.application.graph.Lifecycle;
import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.HttpClientResponseInputStream;
import io.koraframework.http.client.common.response.HttpClientResponseMapperModule;
import io.koraframework.logging.common.MDC;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.mockserver.configuration.ConfigurationProperties;
import org.mockserver.integration.ClientAndServer;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import static java.time.Duration.ofMillis;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;

@TestMethodOrder(MethodOrderer.Random.class)
@ExtendWith(HttpClientTestBase.MdcInterceptor.class)
public abstract class HttpClientTestBase {
    public static class MdcInterceptor implements InvocationInterceptor {
        private final MDC mdc = new MDC();

        @Override
        public void interceptTestMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext, ExtensionContext extensionContext) throws Throwable {
            ScopedValue.where(MDC.VALUE, mdc).call(invocation::proceed);
        }

        @Override
        public void interceptBeforeEachMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext, ExtensionContext extensionContext) throws Throwable {
            ScopedValue.where(MDC.VALUE, mdc).call(invocation::proceed);
        }

        @Override
        public void interceptBeforeAllMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext, ExtensionContext extensionContext) throws Throwable {
            ScopedValue.where(MDC.VALUE, mdc).call(invocation::proceed);
        }

        @Override
        public void interceptAfterAllMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext, ExtensionContext extensionContext) throws Throwable {
            ScopedValue.where(MDC.VALUE, mdc).call(invocation::proceed);
        }

        @Override
        public void interceptAfterEachMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext, ExtensionContext extensionContext) throws Throwable {
            ScopedValue.where(MDC.VALUE, mdc).call(invocation::proceed);
        }
    }

    protected static final LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();

    static {
        ConfigurationProperties.maxRequestBodySize(64 * 1024 * 1024);
    }

    protected final ClientAndServer server = ClientAndServer.startClientAndServer(0);

    private final HttpClient baseClient = this.createClient(new $HttpClientConfig_ConfigValueMapper.HttpClientConfig_Impl(ofMillis(100), ofMillis(500000), null, false));
    private final HttpClient client = this.baseClient
        .with((chain, request) -> chain.process(HttpClientRequest.of(
            request.method(),
            URI.create("http://localhost:" + server.getPort() + request.uri().toString()),
            request.uriTemplate(),
            request.headers(),
            request.body(),
            request.requestTimeout()
        )));

    protected abstract HttpClient createClient(HttpClientConfig config);

    @Test
    protected void testMappedInputStreamSupportsEarlyCloseAndFullRead() throws IOException {
        var bytes = "streamed response".repeat(8192).getBytes(StandardCharsets.UTF_8);
        server.when(request("/stream")).respond(response().withBody(bytes));
        var request = HttpClientRequest.get("/stream").build();
        var mapper = new HttpClientResponseMapperModule() {}.httpClientResponseInputStreamMapper();

        try (var stream = HttpClientResponseInputStream.map(client.execute(request), mapper)) {
            assertThat(stream.read()).isEqualTo((int) bytes[0]);
        }
        try (var stream = HttpClientResponseInputStream.map(client.execute(request), mapper)) {
            assertThat(stream.readAllBytes()).isEqualTo(bytes);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        ctx.getLogger("ROOT").setLevel(Level.OFF);
        ctx.getLogger("io.koraframework.http.client").setLevel(Level.ALL);
        if (this.baseClient instanceof Lifecycle lifecycle) {
            lifecycle.init();
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        if (this.baseClient instanceof Lifecycle lifecycle) {
            lifecycle.release();
        }
        server.stop();
    }

    protected ResponseWithBody call(HttpClient client, HttpClientRequest request) {
        try (var response = client.execute(request);
             var body = response.body();
             var is = body.asInputStream()) {
            return new ResponseWithBody(response, is.readAllBytes());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    protected ResponseWithBody call(HttpClientRequest request) {
        try (var response = client.execute(request);
             var body = response.body();
             var is = body.asInputStream()) {
            return new ResponseWithBody(response, is.readAllBytes());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
