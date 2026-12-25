package io.koraframework.http.server.undertow;

import io.koraframework.application.graph.ValueOf;
import io.koraframework.http.server.common.HttpServer;
import io.koraframework.http.server.common.HttpServerConfig;
import io.koraframework.http.server.common.HttpServerTestKit;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.common.body.HttpBodyOutput;
import io.koraframework.http.server.common.RawHttpClient;
import io.koraframework.http.server.common.request.HttpRequestHandlerUtils;
import io.koraframework.http.server.common.request.HttpServerRequestHandlerImpl;
import io.koraframework.http.server.common.response.HttpServerResponse;
import io.koraframework.http.server.common.router.HttpServerRouter;
import io.koraframework.http.server.common.telemetry.HttpServerTelemetry;
import io.koraframework.http.server.undertow.handler.KoraRequestProcessingHttpHandler;
import io.koraframework.http.server.undertow.request.UndertowHttpHeaders;
import io.undertow.util.HeaderMap;
import io.undertow.util.HttpString;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class UndertowHttpServerTest extends HttpServerTestKit {

    @ParameterizedTest
    @CsvSource({
        "/x/a%2Fb, a/b",
        "/x/a%2fb, a/b",
        "/x/a%252Fb, a%2Fb",
        "/x/a%252fb, a%2fb",
        "/x/100%25, 100%",
        "/x/%2525%2F, %25/",
        "/x/a%20b%25, a b%",
        "/x/%252F;p=%2F, %2F",
        "/x/a%5Cb, a\\b",
        "/x/a%5cb, a\\b",
        "/x/a%5Cb%252F, a\\b%2F",
    })
    void stringPathParameterIsDecodedOnce(String path, String expected) throws Exception {
        // the same call the generated controller code makes for a String @Path parameter
        startServer(HttpServerRequestHandlerImpl.get("/x/{id}", request ->
            HttpServerResponse.of(200, HttpBody.plaintext(HttpRequestHandlerUtils.parsePathString(request, "id")))));
        try (var raw = new RawHttpClient(port())) {
            var rs = raw.exchange("GET", path);
            assertThat(rs.code()).isEqualTo(200);
            assertThat(new String(rs.body(), StandardCharsets.UTF_8)).isEqualTo(expected);
        }
    }

    @Test
    void encodedPercentMatchesLiteralRoute() throws Exception {
        startServer(
            HttpServerRequestHandlerImpl.get("/offers/100%", request ->
                HttpServerResponse.of(200, HttpBody.plaintext("literal"))),
            HttpServerRequestHandlerImpl.get("/offers/{id}", request ->
                HttpServerResponse.of(200, HttpBody.plaintext("parameterized")))
        );
        try (var raw = new RawHttpClient(port())) {
            var response = raw.exchange("GET", "/offers/100%25");
            assertThat(response.code()).isEqualTo(200);
            assertThat(new String(response.body(), StandardCharsets.UTF_8)).isEqualTo("literal");
        }
    }

    @Test
    void requestStartTimeIsOnTheNanoTimeClock() throws Exception {
        var seen = new AtomicLong();
        startServer(HttpServerRequestHandlerImpl.get("/start-time", request -> {
            seen.set(request.requestStartTimeInNanos());
            return HttpServerResponse.of(200);
        }));
        long before = System.nanoTime();
        try (var response = client.newCall(request("/start-time").get().build()).execute()) {
            assertThat(response.code()).isEqualTo(200);
        }
        long after = System.nanoTime();
        // DefaultHttpServerObservation measures processingTime as System.nanoTime() - requestStartTimeInNanos()
        assertThat(seen.get()).isBetween(before, after);
    }

    @Test
    void requestHeaderValuesFollowListEquality() {
        var headerMap = new HeaderMap();
        headerMap.addAll(HttpString.tryFromString("Accept"), List.of("a", "b"));
        headerMap.add(HttpString.tryFromString("X-A"), "1");
        var headers = new UndertowHttpHeaders(headerMap);
        var copy = headers.toMutable();

        assertThat(headers.getAll("accept")).isEqualTo(List.of("a", "b"));
        assertThat(headers.getAll("accept").hashCode()).isEqualTo(List.of("a", "b").hashCode());
        assertThat(headers.equals(copy)).isTrue();
        assertThat(copy.equals(headers)).isTrue();
        assertThat(headers.hashCode()).isEqualTo(copy.hashCode());
    }

    @Test
    void responseBodyIsMaterializedOnVirtualThreadAndClosedOnIoThread() throws Exception {
        var writeThread = new AtomicReference<Thread>();
        var closeThread = new AtomicReference<Thread>();
        var closed = new CountDownLatch(1);
        var body = new HttpBodyOutput() {
            @Override
            public long contentLength() {
                return -1;
            }

            @Override
            public String contentType() {
                return "application/json";
            }

            @Override
            public void write(OutputStream os) throws IOException {
                writeThread.set(Thread.currentThread());
                os.write("{\"message\":\"ok\"}".getBytes(StandardCharsets.UTF_8));
            }

            @Override
            public void close() {
                closeThread.set(Thread.currentThread());
                closed.countDown();
            }
        };
        startServer(HttpServerRequestHandlerImpl.get("/thread-ownership", _ -> HttpServerResponse.of(200, body)));

        try (var response = client.newCall(request("/thread-ownership").get().build()).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.body().string()).isEqualTo("{\"message\":\"ok\"}");
        }

        assertThat(closed.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(writeThread.get()).isNotNull();
        assertThat(writeThread.get().isVirtual()).isTrue();
        assertThat(closeThread.get()).isNotNull();
        assertThat(closeThread.get().isVirtual()).isFalse();
        assertThat(closeThread.get().getName()).contains("XNIO").contains("I/O");
    }

    @Test
    void largeResponseBodyIsProducedOnVirtualThreadAndStreamedByIoThread() throws Exception {
        var expected = new byte[256 * 1024];
        Arrays.fill(expected, (byte) 'a');
        var writeThread = new AtomicReference<Thread>();
        var closeThread = new AtomicReference<Thread>();
        var closed = new CountDownLatch(1);
        var body = new HttpBodyOutput() {
            @Override
            public long contentLength() {
                return -1;
            }

            @Override
            public String contentType() {
                return "application/octet-stream";
            }

            @Override
            public void write(OutputStream os) throws IOException {
                writeThread.set(Thread.currentThread());
                for (var offset = 0; offset < expected.length; offset += 4096) {
                    os.write(expected, offset, Math.min(4096, expected.length - offset));
                }
            }

            @Override
            public void close() {
                closeThread.set(Thread.currentThread());
                closed.countDown();
            }
        };
        startServer(HttpServerRequestHandlerImpl.get("/large-thread-ownership", _ -> HttpServerResponse.of(200, body)));

        try (var response = client.newCall(request("/large-thread-ownership").get().build()).execute()) {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.body().bytes()).isEqualTo(expected);
        }

        assertThat(closed.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(writeThread.get()).isNotNull();
        assertThat(writeThread.get().isVirtual()).isTrue();
        assertThat(closeThread.get()).isNotNull();
        assertThat(closeThread.get().isVirtual()).isFalse();
        assertThat(closeThread.get().getName()).contains("XNIO").contains("I/O");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expectContinueIsAnsweredWith100ContinueBeforeBodyIsSent(boolean chunked) throws Exception {
        startServer(HttpServerRequestHandlerImpl.post("/upload", request -> {
            try (var body = request.body(); var is = body.asInputStream()) {
                return HttpServerResponse.of(200, HttpBody.plaintext(new String(is.readAllBytes(), StandardCharsets.UTF_8)));
            }
        }));

        try (var raw = new RawHttpClient(port())) {
            var framing = chunked ? "Transfer-Encoding: chunked" : "Content-Length: 5";
            raw.send("POST /upload HTTP/1.1\r\nHost: localhost\r\n" + framing + "\r\nExpect: 100-continue\r\n\r\n");
            assertThat(raw.readHead().code()).isEqualTo(100);

            raw.send(chunked ? "5\r\nhello\r\n0\r\n\r\n" : "hello");
            var response = raw.readResponse(false);
            assertThat(response.code()).isEqualTo(200);
            assertThat(new String(response.body(), StandardCharsets.UTF_8)).isEqualTo("hello");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expectContinueCanReceiveFinalResponseWithoutSendingBody(boolean openRequestStream) throws Exception {
        startServer(HttpServerRequestHandlerImpl.post("/upload", request -> {
            if (openRequestStream) {
                request.body().asInputStream();
            }
            return HttpServerResponse.of(403);
        }));

        try (var raw = new RawHttpClient(port())) {
            raw.send("POST /upload HTTP/1.1\r\nHost: localhost\r\nContent-Length: 5\r\nExpect: 100-continue\r\n\r\n");
            assertThat(raw.readHead().code()).isEqualTo(403);
        }
    }

    /**
     * Undertow specifics of {@link KoraRequestProcessingHttpHandler} on top of {@link HttpServerTestKit.ResponseBodyTest}:
     * bodies of unknown length up to 64 KiB are buffered and sent with a Content-Length, larger ones are streamed
     * chunked in 16 KiB pieces with at most 4 chunks pending on a slow client.
     */
    @Nested
    class UndertowResponseBody {

        static final int SMALL_BODY_THRESHOLD = 64 * 1024;
        static final int STREAM_CHUNK_SIZE = 16 * 1024;
        static final int MAX_PENDING_CHUNKS = 4;

        @ParameterizedTest(name = "{0} bytes, declared length: {1}")
        @CsvSource({
            "0, false", "1, false", "65535, false", "65536, false", "65537, false", "81920, false", "1048583, false",
            "0, true", "65536, true", "65537, true", "1048583, true"
        })
        void bodyIsBufferedUpToThresholdAndChunkedAboveIt(int size, boolean declaredLength) throws Exception {
            var data = payload(size, size);
            var body = new TrackingBody(declaredLength ? size : -1, os -> {
                // small writes, so crossing the threshold happens in the middle of a write sequence
                for (var offset = 0; offset < data.length; offset += 1000) {
                    os.write(data, offset, Math.min(1000, data.length - offset));
                }
            });
            startServer(HttpServerRequestHandlerImpl.get("/body", _ -> HttpServerResponse.of(200, body)));

            try (var response = client.newCall(request("/body").get().build()).execute()) {
                assertThat(response.code()).isEqualTo(200);
                assertThat(response.body().bytes()).isEqualTo(data);
                if (declaredLength || size <= SMALL_BODY_THRESHOLD) {
                    assertThat(response.header("Content-Length")).isEqualTo(Integer.toString(size));
                    assertThat(response.header("Transfer-Encoding")).isNull();
                } else {
                    assertThat(response.header("Content-Length")).isNull();
                    assertThat(response.header("Transfer-Encoding")).isEqualToIgnoringCase("chunked");
                }
            }
            body.assertClosedOnce();
        }

        @Test
        void slowClientKeepsAtMostPendingChunksInMemory() throws Exception {
            var chunk = payload(STREAM_CHUNK_SIZE, 6);
            var total = 32L * 1024 * 1024;
            var produced = new AtomicLong();
            var body = new TrackingBody(-1, os -> {
                while (produced.get() < total) {
                    os.write(chunk);
                    produced.addAndGet(chunk.length);
                }
            });
            startServer(HttpServerRequestHandlerImpl.get("/slow", _ -> HttpServerResponse.of(200, body)));

            try (var raw = new RawHttpClient(port(), 16 * 1024)) {
                raw.send(RawHttpClient.request("GET", "/slow"));
                var head = raw.readHead();
                assertThat(head.header("Transfer-Encoding")).isEqualToIgnoringCase("chunked");

                Thread.sleep(250);
                var stalledAt = produced.get();
                Thread.sleep(250);
                assertThat(stalledAt).isLessThan(total);
                assertThat(produced.get()).isLessThanOrEqualTo(stalledAt + (long) MAX_PENDING_CHUNKS * STREAM_CHUNK_SIZE);

                assertThat(raw.readBody(head)).hasSize((int) total);
            }
            body.assertClosedOnce();
        }
    }

    @Override
    protected HttpServer httpServer(ValueOf<? extends HttpServerConfig> config, HttpServerRouter httpServerRouter, HttpServerTelemetry telemetry) {
        return new UndertowHttpServer(
            "test",
            valueOf(new UndertowConfig() {}),
            valueOf(new UndertowHttpServerFactoryModule("test", "httpServer").handler(valueOf(new UndertowConfig() {}), config.get(), httpServerRouter, (_, _, _) -> telemetry, null)),
            null,
            (ValueOf<HttpServerConfig>) config,
            null
        );
    }
}
