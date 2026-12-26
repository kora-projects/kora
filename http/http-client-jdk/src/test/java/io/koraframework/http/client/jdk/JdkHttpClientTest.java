package io.koraframework.http.client.jdk;

import com.sun.net.httpserver.HttpServer;
import io.koraframework.common.telemetry.OpentelemetryContext;
import io.koraframework.http.client.common.HttpClient;
import io.koraframework.http.client.common.HttpClientConfig;
import io.koraframework.http.client.common.HttpClientTest;
import io.koraframework.http.client.common.exception.HttpClientEncoderException;
import io.koraframework.http.client.common.exception.HttpClientTimeoutException;
import io.koraframework.http.client.common.exception.HttpClientUnknownException;
import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.request.form.MultipartWriterUtils;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.body.HttpBodyOutput;
import io.koraframework.http.common.body.JsonHttpBodyOutput;
import io.koraframework.http.common.form.FormMultipart;
import io.koraframework.json.common.JsonWriter;
import io.koraframework.logging.common.MDC;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdkHttpClientTest extends HttpClientTest {

    @Test
    void transportOwnedHeadersAreNotCopiedToJdkRequest() {
        assertThat(JdkHttpClient.isRestrictedHeader("Host")).isTrue();
        assertThat(JdkHttpClient.isRestrictedHeader("Content-Length")).isTrue();
        assertThat(JdkHttpClient.isRestrictedHeader("Authorization")).isFalse();
    }

    @Test
    void readTimeoutFromConfigIsApplied() throws Exception {
        var release = new CountDownLatch(1);
        var slowServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        slowServer.createContext("/", exchange -> {
            try {
                release.await(5, TimeUnit.SECONDS);
                exchange.sendResponseHeaders(200, -1);
            } catch (InterruptedException ignored) {
            } finally {
                exchange.close();
            }
        });
        slowServer.start();
        try {
            var baseConfig = new HttpClientConfig() {
                @Override
                public Duration readTimeout() {
                    return Duration.ofMillis(200);
                }

                @Override
                public @Nullable HttpClientProxyConfig proxy() {
                    return null;
                }
            };
            var wrapper = new JdkHttpClientWrapper(new JdkHttpClientConfig() {}, baseConfig, null);
            wrapper.init();
            var client = new JdkHttpClientFactoryModule("httpClient").jdkHttpClient(wrapper.value(), baseConfig);
            var request = HttpClientRequest.get("http://localhost:" + slowServer.getAddress().getPort() + "/").build();

            assertThatThrownBy(() -> client.execute(request))
                .isInstanceOf(HttpClientTimeoutException.class);
        } finally {
            release.countDown();
            slowServer.stop(0);
        }
    }

    @Test
    void zeroReadTimeoutMeansNoTimeout() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            var client = new JdkHttpClient(java.net.http.HttpClient.newHttpClient(), Duration.ZERO);
            var request = HttpClientRequest.get("http://localhost:" + server.getAddress().getPort() + "/").build();

            try (var response = client.execute(request)) {
                assertThat(response.code()).isEqualTo(200);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void proxyTunnel407HasReadableBody() throws Exception {
        try (var proxy = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (var sock = proxy.accept()) {
                    readHead(sock.getInputStream());
                    writeResponse(sock.getOutputStream(), "407 Proxy Authentication Required", "denied", "Proxy-Authenticate: Basic realm=\"proxy\"\r\n");
                } catch (IOException ignored) {
                }
            });
            var proxyConfig = new HttpClientConfig.HttpClientProxyConfig() {
                @Override
                public String host() {
                    return "127.0.0.1";
                }

                @Override
                public int port() {
                    return proxy.getLocalPort();
                }

                @Override
                public @Nullable List<String> nonProxyHosts() {
                    return null;
                }

                @Override
                public @Nullable String user() {
                    return null;
                }

                @Override
                public @Nullable String password() {
                    return null;
                }
            };
            var baseConfig = new HttpClientConfig() {
                @Override
                public @Nullable HttpClientProxyConfig proxy() {
                    return proxyConfig;
                }
            };
            var wrapper = new JdkHttpClientWrapper(new JdkHttpClientConfig() {}, baseConfig, null);
            wrapper.init();
            try {
                var client = new JdkHttpClientFactoryModule("httpClient").jdkHttpClient(wrapper.value(), baseConfig);
                var response = client.execute(HttpClientRequest.get("https://upstream.example/x").build());
                assertThat(response.code()).isEqualTo(407);
                try (var body = response.body().asInputStream()) {
                    assertThat(body).isNotNull();
                    body.readAllBytes();
                }
                response.close();
            } finally {
                wrapper.release();
            }
        }
    }

    @Test
    void releaseClosesPooledConnections() throws Exception {
        var closed = new CountDownLatch(1);
        try (var ss = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (var sock = ss.accept()) {
                    var in = sock.getInputStream();
                    readHead(in);
                    writeResponse(sock.getOutputStream(), "200 OK", "ok", "");
                    while (in.read() >= 0) ;
                } catch (IOException ignored) {
                } finally {
                    closed.countDown();
                }
            });
            var baseConfig = new HttpClientConfig() {
                @Override
                public @Nullable HttpClientProxyConfig proxy() {
                    return null;
                }
            };
            var wrapper = new JdkHttpClientWrapper(new JdkHttpClientConfig() {}, baseConfig, null);
            wrapper.init();
            var client = new JdkHttpClientFactoryModule("httpClient").jdkHttpClient(wrapper.value(), baseConfig);
            try (var response = client.execute(HttpClientRequest.get("http://127.0.0.1:" + ss.getLocalPort() + "/").build())) {
                assertThat(response.code()).isEqualTo(200);
                assertThat(response.body().asInputStream().readAllBytes()).asString(StandardCharsets.UTF_8).isEqualTo("ok");
            }
            wrapper.release();
            assertThat(closed.await(3, TimeUnit.SECONDS)).as("pooled connection closed after release").isTrue();
        }
    }

    @Test
    void releaseDoesNotHangOnUnconsumedResponse() throws Exception {
        var serverDone = new CountDownLatch(1);
        try (var ss = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (var sock = ss.accept()) {
                    var in = sock.getInputStream();
                    readHead(in);
                    var out = sock.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 1000000\r\n\r\npartial".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    while (in.read() >= 0) ;
                } catch (IOException ignored) {
                } finally {
                    serverDone.countDown();
                }
            });
            var baseConfig = new HttpClientConfig() {
                @Override
                public @Nullable HttpClientProxyConfig proxy() {
                    return null;
                }
            };
            var wrapper = new JdkHttpClientWrapper(new JdkHttpClientConfig() {}, baseConfig, null);
            wrapper.init();
            var client = new JdkHttpClientFactoryModule("httpClient").jdkHttpClient(wrapper.value(), baseConfig);
            var response = client.execute(HttpClientRequest.get("http://127.0.0.1:" + ss.getLocalPort() + "/").build());
            assertThat(response.code()).isEqualTo(200);

            var released = new CountDownLatch(1);
            Thread.ofVirtual().start(() -> {
                wrapper.release();
                released.countDown();
            });
            assertThat(released.await(10, TimeUnit.SECONDS)).as("release() returns with an open response").isTrue();
            assertThat(serverDone.await(3, TimeUnit.SECONDS)).as("connection closed after release").isTrue();
        }
    }

    private static void readHead(InputStream in) throws IOException {
        var head = new StringBuilder();
        int c;
        while (!head.toString().endsWith("\r\n\r\n") && (c = in.read()) >= 0) {
            head.append((char) c);
        }
    }

    private static void writeResponse(OutputStream out, String status, String body, String extraHeaders) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + status + "\r\nContent-Length: " + bytes.length + "\r\n" + extraHeaders + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    @Test
    void streamingBodyWithReusedBufferIsSentIntact() throws Exception {
        var data = randomBytes(4 * 1024 * 1024);
        var body = HttpBodyOutput.octetStream(os -> {
            var buf = new byte[16 * 1024];
            var in = new ByteArrayInputStream(data);
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
        });

        assertThat(postToEchoServer(body).get("/")).isEqualTo(data);
    }

    @Test
    void inputStreamBodyIsSentIntact() throws Exception {
        var data = randomBytes(1024 * 1024);

        assertThat(postToEchoServer(HttpBodyOutput.octetStream(new ByteArrayInputStream(data))).get("/")).isEqualTo(data);
    }

    @Test
    void streamingBodyIsNotReplayedOnRedirect() throws Exception {
        var data = "streamed-body".getBytes(StandardCharsets.UTF_8);
        assertThat(postOneShotWithRedirect(HttpBodyOutput.octetStream(new ByteArrayInputStream(data)))).isEqualTo(data);

        var file = FormMultipart.file("file", "a.bin", HttpBodyOutput.octetStream(new ByteArrayInputStream(data)));
        var multipart = MultipartWriterUtils.write("b0undary", List.of(new FormMultipart.FormPart.MultipartData("field", "value"), file));
        assertThat(new String(postOneShotWithRedirect(multipart), StandardCharsets.UTF_8)).contains("value", "streamed-body");
    }

    private static byte[] postOneShotWithRedirect(HttpBodyOutput body) throws Exception {
        var received = new ConcurrentHashMap<String, byte[]>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                received.put(exchange.getRequestURI().getPath(), exchange.getRequestBody().readAllBytes());
                if (exchange.getRequestURI().getPath().equals("/redirect")) {
                    exchange.getResponseHeaders().add("Location", "/target");
                    exchange.sendResponseHeaders(307, -1);
                } else {
                    exchange.sendResponseHeaders(200, -1);
                }
            }
        });
        server.start();
        try {
            var client = new JdkHttpClient(java.net.http.HttpClient.newBuilder().followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build());
            var request = HttpClientRequest.post("http://localhost:" + server.getAddress().getPort() + "/redirect").body(body).build();

            assertThatThrownBy(() -> client.execute(request).close())
                .isInstanceOf(HttpClientEncoderException.class);
            assertThat(received).doesNotContainKey("/target");
            return received.get("/redirect");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void replayableStreamingBodyIsResentOnRedirect() throws Exception {
        JsonWriter<String> writer = (gen, v) -> {
            gen.writeStartObject();
            gen.writeStringProperty("name", v);
            gen.writeEndObject();
        };
        assertThat(postWithRedirect(new JsonHttpBodyOutput<>(writer, "bob"))).isEqualTo("{\"name\":\"bob\"}".getBytes(StandardCharsets.UTF_8));
        assertThat(postWithRedirect(HttpBodyOutput.octetStream(os -> os.write("hello".getBytes(StandardCharsets.UTF_8))))).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
        assertThat(postWithRedirect(HttpBody.octetStream(ByteBuffer.allocateDirect(5).put("hello".getBytes(StandardCharsets.UTF_8)).flip()))).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
        var multipart = MultipartWriterUtils.write("b0undary", List.of(new FormMultipart.FormPart.MultipartData("field", "value")));
        assertThat(new String(postWithRedirect(multipart), StandardCharsets.UTF_8))
            .isEqualTo("--b0undary\r\ncontent-disposition: form-data; name=\"field\"\r\ncontent-type: text/plain;charset=utf-8\r\n\r\nvalue\r\n--b0undary--");
    }

    private static byte[] postWithRedirect(HttpBodyOutput body) throws Exception {
        var received = new ConcurrentHashMap<String, byte[]>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                received.put(exchange.getRequestURI().getPath(), exchange.getRequestBody().readAllBytes());
                if (exchange.getRequestURI().getPath().equals("/redirect")) {
                    exchange.getResponseHeaders().add("Location", "/target");
                    exchange.sendResponseHeaders(307, -1);
                } else {
                    exchange.sendResponseHeaders(200, -1);
                }
            }
        });
        server.start();
        try {
            var client = new JdkHttpClient(java.net.http.HttpClient.newBuilder().followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build());
            var request = HttpClientRequest.post("http://localhost:" + server.getAddress().getPort() + "/redirect").body(body).build();
            try (var rs = client.execute(request)) {
                assertThat(rs.code()).isEqualTo(200);
            }
            return received.get("/target");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void errorInStreamingBodyFailsRequest() throws Exception {
        try (var serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var client = new JdkHttpClient(java.net.http.HttpClient.newHttpClient(), Duration.ofSeconds(5));
            var error = new StackOverflowError();
            var request = HttpClientRequest.post("http://127.0.0.1:" + serverSocket.getLocalPort() + "/")
                .body(HttpBodyOutput.octetStream(os -> {
                    throw error;
                }))
                .build();

            assertThatThrownBy(() -> client.execute(request).close())
                .isInstanceOf(HttpClientEncoderException.class)
                .hasCause(error);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Timeout(30)
    void streamingBodyIsResentInFullWhenRedirectDidNotReadIt(boolean firstWriteIsInItsSource) throws Exception {
        var data = randomBytes(256 * 1024);
        var redirectAfterBytes = firstWriteIsInItsSource ? 1 : Http2RedirectServer.INITIAL_WINDOW;
        try (var server = new Http2RedirectServer(redirectAfterBytes)) {
            var source = ByteBuffer.wrap(data);
            var writes = new AtomicInteger();
            var running = new AtomicInteger();
            var overlapped = new AtomicBoolean();
            var body = HttpBodyOutput.octetStream(os -> {
                var first = writes.incrementAndGet() == 1;
                if (running.incrementAndGet() > 1) {
                    overlapped.set(true);
                }
                try {
                    source.rewind();
                    var chunk = new byte[16 * 1024];
                    while (source.hasRemaining()) {
                        source.get(chunk);
                        os.write(chunk);
                        if (first && firstWriteIsInItsSource && source.position() == chunk.length) {
                            assertThat(server.targetRequested.await(10, TimeUnit.SECONDS)).isTrue();
                        }
                    }
                } catch (InterruptedException e) {
                    throw new IOException(e);
                } finally {
                    running.decrementAndGet();
                }
            });
            var client = new JdkHttpClient(java.net.http.HttpClient.newBuilder().followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build());
            client.execute(HttpClientRequest.get(server.uri("/upgrade")).build()).close();

            try (var response = client.execute(HttpClientRequest.post(server.uri("/redirect")).body(body).build())) {
                assertThat(response.code()).isEqualTo(200);
            }

            assertThat(running).as("writes that outlived the call").hasValue(0);
            assertThat(writes).hasValue(2);
            assertThat(overlapped).isFalse();
            assertThat(server.targetBody.get(10, TimeUnit.SECONDS)).isEqualTo(data);
        }
    }

    @Test
    void streamingBodyIsWrittenInContextOfCaller() throws Exception {
        var scoped = ScopedValue.<String>newInstance();
        var threadLocal = new ThreadLocal<String>();
        var contextKey = ContextKey.<String>named("test");
        var seenByWriter = new CopyOnWriteArrayList<String>();
        var seenByTransport = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(200, -1);
            }
        });
        server.start();
        try {
            var proxySelector = new ProxySelector() {
                @Override
                public List<Proxy> select(URI uri) {
                    seenByTransport.add(Context.current().get(contextKey) + " " + MDC.get().values().keySet());
                    return List.of(Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(URI uri, SocketAddress sa, IOException e) {
                }
            };
            var client = new JdkHttpClient(java.net.http.HttpClient.newBuilder().proxy(proxySelector).build());
            var mdc = new MDC();
            mdc.put0("key", "value");
            threadLocal.set("thread");
            var context = ScopedValue.where(scoped, "scope")
                .where(MDC.VALUE, mdc)
                .where(OpentelemetryContext.VALUE, Context.root().with(contextKey, "trace"));
            for (int i = 0; i < 2; i++) {
                context.call(() -> {
                    var body = HttpBodyOutput.octetStream(os -> {
                        seenByWriter.add(scoped.orElse("unbound") + " " + threadLocal.get());
                        os.write(1);
                    });
                    client.execute(HttpClientRequest.post("http://localhost:" + server.getAddress().getPort() + "/").body(body).build()).close();
                    return null;
                });
            }
        } finally {
            server.stop(0);
        }

        assertThat(seenByWriter).containsExactly("scope thread", "scope thread");
        assertThat(seenByTransport).isNotEmpty().containsOnly("trace [key]");
    }

    @Test
    @Timeout(30)
    void streamingBodyWriterStopsWhenRequestTimesOut() throws Exception {
        var finished = new CountDownLatch(1);
        try (var serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (var socket = serverSocket.accept()) {
                    readHead(socket.getInputStream());
                    writeResponse(socket.getOutputStream(), "200 OK", "", "");
                    finished.await(30, TimeUnit.SECONDS);
                } catch (IOException | InterruptedException ignored) {
                }
            });
            var client = new JdkHttpClient(java.net.http.HttpClient.newHttpClient());
            var uri = "http://127.0.0.1:" + serverSocket.getLocalPort() + "/";
            client.execute(HttpClientRequest.get(uri).build()).close();
            var body = new LargeBody();
            var request = HttpClientRequest.post(uri).body(HttpBodyOutput.octetStream(body)).requestTimeout(Duration.ofMillis(500)).build();

            assertThatThrownBy(() -> client.execute(request).close())
                .isInstanceOf(HttpClientTimeoutException.class);
            assertThat(body.usedBy).containsOnly(Thread.currentThread());
        } finally {
            finished.countDown();
        }
    }

    @Test
    void streamingBodyWriterStopsWhenCallerIsInterrupted() throws Exception {
        try (var serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var client = new JdkHttpClient(java.net.http.HttpClient.newHttpClient());
            var body = new LargeBody();
            var request = HttpClientRequest.post("http://127.0.0.1:" + serverSocket.getLocalPort() + "/").body(HttpBodyOutput.octetStream(body)).build();
            var error = new CompletableFuture<Throwable>();
            var interrupted = new AtomicBoolean();
            var thread = Thread.ofVirtual().start(() -> {
                try {
                    client.execute(request).close();
                    error.complete(null);
                } catch (Throwable e) {
                    interrupted.set(Thread.currentThread().isInterrupted());
                    error.complete(e);
                }
            });
            assertThat(body.started.await(10, TimeUnit.SECONDS)).isTrue();
            thread.interrupt();

            assertThat(error.get(10, TimeUnit.SECONDS)).isInstanceOf(HttpClientUnknownException.class).hasCauseInstanceOf(InterruptedException.class);
            assertThat(interrupted).isTrue();
            assertThat(body.usedBy).containsOnly(thread);
            try (var socket = serverSocket.accept()) {
                socket.setSoTimeout(10_000);
                assertThatCode(() -> readUntilClosed(socket)).doesNotThrowAnyException();
            }
        }
    }

    private static byte[] readUntilClosed(Socket socket) throws IOException {
        var received = new ByteArrayOutputStream();
        try {
            socket.getInputStream().transferTo(received);
        } catch (SocketTimeoutException e) {
            throw e;
        } catch (SocketException connectionReset) {
            return received.toByteArray();
        }
        return received.toByteArray();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Timeout(30)
    void bodyWithRefusedChunkIsNeverCompleted(boolean interruptStatusIsKept) throws Exception {
        var received = new CompletableFuture<String>();
        try (var serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (var socket = serverSocket.accept()) {
                    var request = new StringBuilder();
                    var in = socket.getInputStream();
                    int c;
                    while (request.indexOf("\r\n0\r\n\r\n") < 0 && (c = in.read()) >= 0) {
                        request.append((char) c);
                    }
                    received.complete(request.toString());
                    writeResponse(socket.getOutputStream(), "200 OK", "", "");
                } catch (IOException connectionReset) {
                    received.complete("");
                }
            });
            var client = new JdkHttpClient(java.net.http.HttpClient.newHttpClient());
            var body = HttpBodyOutput.octetStream(os -> {
                var writer = new PrintWriter(os);
                writer.println("first");
                writer.flush();
                Thread.currentThread().interrupt();
                writer.println("second".repeat(10_000));
                writer.flush();
                if (!interruptStatusIsKept) {
                    Thread.interrupted();
                    writer.println("third");
                    writer.flush();
                }
            });
            var request = HttpClientRequest.post("http://127.0.0.1:" + serverSocket.getLocalPort() + "/").body(body).build();

            assertThatThrownBy(() -> client.execute(request).close())
                .isInstanceOf(interruptStatusIsKept ? HttpClientUnknownException.class : HttpClientEncoderException.class);
            assertThat(Thread.interrupted()).isEqualTo(interruptStatusIsKept);
            assertThat(received.get(10, TimeUnit.SECONDS)).doesNotEndWith("\r\n0\r\n\r\n");
        }
    }

    @Test
    void failureOfTransportKeepsTypeAndShowsCaller() {
        var proxySelector = new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                throw new IllegalStateException("proxy selector");
            }

            @Override
            public void connectFailed(URI uri, SocketAddress sa, IOException e) {
            }
        };
        var client = new JdkHttpClient(java.net.http.HttpClient.newBuilder().proxy(proxySelector).build());
        var request = HttpClientRequest.post("http://127.0.0.1:1/").body(HttpBodyOutput.octetStream(os -> os.write(1))).build();

        assertThatThrownBy(() -> client.execute(request).close())
            .isInstanceOf(IllegalStateException.class)
            .satisfies(e -> assertThat(e.getStackTrace()).anyMatch(frame -> frame.getMethodName().contains("failureOfTransportKeepsTypeAndShowsCaller")));
    }

    private static final class LargeBody extends InputStream {
        private final CountDownLatch started = new CountDownLatch(1);
        private final Set<Thread> usedBy = ConcurrentHashMap.newKeySet();
        private int remaining = 32 * 1024 * 1024;

        @Override
        public int read() {
            usedBy.add(Thread.currentThread());
            started.countDown();
            return remaining-- > 0 ? 0 : -1;
        }

        @Override
        public void close() {
            usedBy.add(Thread.currentThread());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void interruptedRequestKeepsInterruptStatus(boolean duringSecondAttempt) throws Exception {
        try (var serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            serverSocket.setSoTimeout(10_000);
            var client = new JdkHttpClient(java.net.http.HttpClient.newHttpClient());
            var request = HttpClientRequest.post("http://127.0.0.1:" + serverSocket.getLocalPort() + "/slow").build();
            var error = new CompletableFuture<Throwable>();
            var interrupted = new AtomicBoolean();
            var thread = Thread.ofVirtual().start(() -> {
                try {
                    client.execute(request).close();
                    error.complete(null);
                } catch (Throwable e) {
                    interrupted.set(Thread.currentThread().isInterrupted());
                    error.complete(e);
                }
            });
            if (duringSecondAttempt) {
                try (var socket = serverSocket.accept()) {
                    readHead(socket.getInputStream());
                }
            }
            try (var socket = serverSocket.accept()) {
                readHead(socket.getInputStream());
                thread.interrupt();

                assertThat(error.get(10, TimeUnit.SECONDS)).isInstanceOf(HttpClientUnknownException.class);
                assertThat(interrupted).isTrue();
            }
        }
    }

    private static byte[] randomBytes(int size) {
        var bytes = new byte[size];
        new Random(42).nextBytes(bytes);
        return bytes;
    }

    private static Map<String, byte[]> postToEchoServer(HttpBodyOutput body) throws IOException {
        var received = new ConcurrentHashMap<String, byte[]>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                received.put(exchange.getRequestURI().getPath(), exchange.getRequestBody().readAllBytes());
                exchange.sendResponseHeaders(200, -1);
            }
        });
        server.start();
        try {
            var client = new JdkHttpClient(java.net.http.HttpClient.newHttpClient());
            var request = HttpClientRequest.post("http://localhost:" + server.getAddress().getPort() + "/").body(body).build();
            try (var response = client.execute(request)) {
                assertThat(response.code()).isEqualTo(200);
            }
            return received;
        } finally {
            server.stop(0);
        }
    }

    @Override
    protected HttpClient createClient(HttpClientConfig config) {
        var client = java.net.http.HttpClient.newBuilder()
            .connectTimeout(config.connectTimeout());
        return new JdkHttpClient(client.build());
    }
}
