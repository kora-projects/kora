package io.koraframework.http.client.jdk;

import io.koraframework.common.telemetry.OpentelemetryContext;
import io.koraframework.http.client.common.*;
import io.koraframework.http.client.common.exception.*;
import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.HttpClientResponse;
import io.koraframework.http.common.body.HttpBodyOutput;
import io.koraframework.logging.common.MDC;
import io.opentelemetry.context.Context;
import org.jspecify.annotations.Nullable;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.ProtocolException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

public class JdkHttpClient implements HttpClient {
    private final java.net.http.HttpClient httpClient;
    @Nullable
    private final Duration readTimeout;

    public JdkHttpClient(java.net.http.HttpClient client) {
        this(client, null);
    }

    public JdkHttpClient(java.net.http.HttpClient client, @Nullable Duration readTimeout) {
        this.httpClient = client;
        this.readTimeout = readTimeout != null && readTimeout.isPositive() ? readTimeout : null;
    }

    @Override
    public HttpClientResponse execute(HttpClientRequest request) {
        var httpClientRequest = HttpRequest.newBuilder()
            .uri(request.uri());
        var timeout = request.requestTimeout() != null ? request.requestTimeout() : this.readTimeout;
        if (timeout != null) {
            httpClientRequest.timeout(timeout);
        }
        for (var header : request.headers()) {
            if (isRestrictedHeader(header.getKey())) {
                continue;
            }
            if (header.getKey().equalsIgnoreCase("content-type") && request.body().contentType() != null) {
                continue;
            }
            for (var value : header.getValue()) {
                httpClientRequest.header(header.getKey(), value);
            }
        }
        try (var body = request.body()) {
            if (body.contentType() != null) {
                httpClientRequest.header("content-type", body.contentType());
            }
            var bodyPublisher = this.toBodyPublisher(body);
            if (bodyPublisher.contentLength() == 0) {
                // GET/HEAD/DELETE built without a publisher do not send Content-Length: 0
                switch (request.method()) {
                    case "GET" -> httpClientRequest.GET();
                    case "HEAD" -> httpClientRequest.HEAD();
                    case "DELETE" -> httpClientRequest.DELETE();
                    default -> httpClientRequest.method(request.method(), bodyPublisher);
                }
            } else {
                httpClientRequest.method(request.method(), bodyPublisher);
            }
            try {
                var rs = this.send(httpClientRequest.build(), bodyPublisher);
                return new JdkHttpClientResponse(rs);
            } catch (ProtocolException | java.net.ConnectException | java.net.http.HttpConnectTimeoutException e) {
                throw new HttpClientConnectionException(e);
            } catch (java.net.http.HttpTimeoutException e) {
                throw new HttpClientTimeoutException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new HttpClientUnknownException(e);
            } catch (IOException e) {
                if (e.getCause() instanceof HttpClientException h) {
                    throw h;
                }
                if (bodyPublisher instanceof RequestBodyPublisher r && r.isSubscribed()) {
                    throw e;
                }
                try {
                    var rs = this.send(httpClientRequest.build(), bodyPublisher);
                    return new JdkHttpClientResponse(rs);
                } catch (ProtocolException | java.net.http.HttpConnectTimeoutException e1) {
                    throw new HttpClientConnectionException(e1);
                } catch (java.net.http.HttpTimeoutException e1) {
                    throw new HttpClientTimeoutException(e1);
                } catch (Exception ex) {
                    if (ex instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    throw new HttpClientUnknownException(ex);
                }
            }
        } catch (IOException e) {
            throw new HttpClientUnknownException(e);
        }
    }

    private HttpResponse<InputStream> send(HttpRequest request, HttpRequest.BodyPublisher bodyPublisher) throws IOException, InterruptedException {
        if (bodyPublisher instanceof RequestBodyPublisher streamed) {
            return this.sendStreamed(request, streamed);
        }
        return this.httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
    }

    /**
     * Sends the request on a virtual thread and writes its body on the calling one: {@link HttpBodyOutput#write} may block until the server reads,
     * and may use the scoped values, the thread locals or the transaction of the caller.
     */
    private HttpResponse<InputStream> sendStreamed(HttpRequest request, RequestBodyPublisher body) throws IOException, InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        var context = ScopedValue.where(OpentelemetryContext.VALUE, Context.current())
            .where(MDC.VALUE, MDC.VALUE.isBound() ? MDC.get() : new MDC());
        var response = new FutureTask<HttpResponse<InputStream>>(() -> context.call(() -> this.httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream()))) {
            @Override
            protected void set(HttpResponse<InputStream> value) {
                super.set(value);
                if (this.isCancelled()) {
                    closeAbandoned(value);
                }
            }

            @Override
            protected void done() {
                body.signalChange();
            }
        };
        Thread.ofVirtual().name("http-client-jdk-send").start(response);
        try {
            body.writeUntilDone(response);
            return response.get();
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case IOException io -> throw io;
                case RuntimeException runtime -> throw withCallerFrames(runtime, e);
                case Error error -> throw withCallerFrames(error, e);
                default -> throw new IOException(e.getCause());
            }
        } catch (InterruptedException | RuntimeException | Error e) {
            if (!response.cancel(true) && response.state() == Future.State.SUCCESS) {
                closeAbandoned(response.resultNow());
            }
            throw e;
        }
    }

    private static void closeAbandoned(HttpResponse<InputStream> response) {
        try {
            new JdkHttpClientResponse(response).close();
        } catch (IOException ignored) {
        }
    }

    /**
     * An exception of the send thread does not show who called {@link #execute}; the {@link ExecutionException} was created by the caller.
     */
    private static <T extends Throwable> T withCallerFrames(T thrown, ExecutionException caller) {
        thrown.setStackTrace(Stream.of(thrown.getStackTrace(), caller.getStackTrace()).flatMap(Arrays::stream).toArray(StackTraceElement[]::new));
        return thrown;
    }

    static boolean isRestrictedHeader(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "connection", "content-length", "expect", "host", "upgrade" -> true;
            default -> false;
        };
    }

    private HttpRequest.BodyPublisher toBodyPublisher(HttpBodyOutput body) throws IOException {
        if (body.contentLength() == 0) {
            return HttpRequest.BodyPublishers.noBody();
        }
        var full = body.getFullContentIfAvailable();
        if (full != null) {
            if (full.remaining() == 0) {
                return HttpRequest.BodyPublishers.noBody();
            }
            if (full.hasArray()) {
                return HttpRequest.BodyPublishers.ofByteArray(full.array(), full.arrayOffset(), full.remaining());
            } else {
                return new JdkByteBufferBodyPublisher(full);
            }
        }

        return new RequestBodyPublisher(body);
    }

    /**
     * Every {@link HttpBodyOutput#write} runs on the thread that called {@link #writeUntilDone}, so writes never overlap and none outlives the call;
     * the JDK client only records its demand. A repeated subscription (e.g. a 307/308 redirect) replaces the previous one
     * and fails for a body that can be written only once ({@link HttpBodyOutput#isOneShot()}).
     */
    private static final class RequestBodyPublisher implements HttpRequest.BodyPublisher {
        private final HttpBodyOutput body;
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition changed = lock.newCondition();
        @Nullable
        private StreamSubscription current;

        private RequestBodyPublisher(HttpBodyOutput body) {
            this.body = body;
        }

        @Override
        public long contentLength() {
            return body.contentLength();
        }

        @Override
        public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
            var subscription = new StreamSubscription(subscriber);
            boolean rejected;
            lock.lock();
            try {
                rejected = current != null && body.isOneShot();
                subscription.cancelled = rejected;
                current = subscription;
                changed.signal();
            } finally {
                lock.unlock();
            }
            subscriber.onSubscribe(subscription);
            if (rejected) {
                subscriber.onError(new HttpClientEncoderException(new IllegalStateException("Streaming request body can't be sent twice")));
            }
        }

        private boolean isSubscribed() {
            lock.lock();
            try {
                return current != null;
            } finally {
                lock.unlock();
            }
        }

        private void signalChange() {
            lock.lock();
            try {
                changed.signal();
            } finally {
                lock.unlock();
            }
        }

        private void writeUntilDone(Future<?> response) throws InterruptedException {
            for (var next = this.awaitRequested(response); next != null; next = this.awaitRequested(response)) {
                next.write(response);
            }
        }

        @Nullable
        private StreamSubscription awaitRequested(Future<?> response) throws InterruptedException {
            lock.lock();
            try {
                while (!response.isDone()) {
                    if (current != null && current.isReadyToStart()) {
                        current.started = true;
                        return current;
                    }
                    changed.await();
                }
                return null;
            } finally {
                lock.unlock();
            }
        }

        /**
         * The state shared with the JDK client is guarded by the lock of the publisher. Chunks are copied, because writers reuse their buffers.
         * Once a chunk is refused the body is never completed, even if {@link HttpBodyOutput#write} hides the exception as {@link java.io.PrintWriter} does.
         */
        private final class StreamSubscription implements Flow.Subscription {
            private final Flow.Subscriber<? super ByteBuffer> subscriber;
            private long demand = 0;
            private boolean started = false;
            private boolean cancelled = false;
            @Nullable
            private IllegalArgumentException invalidDemand;
            @Nullable
            private Throwable refusal;

            private StreamSubscription(Flow.Subscriber<? super ByteBuffer> subscriber) {
                this.subscriber = subscriber;
            }

            @Override
            public void request(long n) {
                lock.lock();
                try {
                    if (n <= 0) {
                        invalidDemand = new IllegalArgumentException("Requested " + n + " chunks of the request body, expected a positive number");
                    } else {
                        demand = demand + n < 0 ? Long.MAX_VALUE : demand + n;
                    }
                    changed.signal();
                } finally {
                    lock.unlock();
                }
            }

            @Override
            public void cancel() {
                lock.lock();
                try {
                    cancelled = true;
                    changed.signal();
                } finally {
                    lock.unlock();
                }
            }

            private boolean isReadyToStart() {
                return !started && !cancelled && (demand > 0 || invalidDemand != null);
            }

            private boolean isActive(Future<?> response) {
                return current == this && !cancelled && !response.isDone();
            }

            private void write(Future<?> response) throws InterruptedException {
                Throwable failure = null;
                try (body) {
                    var out = new BufferedOutputStream(new OutputStream() {
                        @Override
                        public void write(int b) {
                            throw new IllegalStateException();
                        }

                        @Override
                        public void write(byte[] b, int off, int len) throws IOException {
                            if (refusal != null) {
                                throw new IOException("An earlier chunk of the request body was refused", refusal);
                            }
                            try {
                                awaitDemand(response);
                                subscriber.onNext(ByteBuffer.wrap(Arrays.copyOfRange(b, off, off + len)));
                            } catch (Throwable e) {
                                refusal = e;
                                throw e;
                            }
                        }
                    });
                    body.write(out);
                    out.flush();
                    if (refusal != null) {
                        throw refusal;
                    }
                } catch (Throwable e) {
                    if (!response.isDone() && Thread.interrupted()) {
                        var interrupted = new InterruptedException("Interrupted while writing the request body");
                        interrupted.addSuppressed(e);
                        throw interrupted;
                    }
                    failure = new HttpClientEncoderException(e);
                }
                lock.lock();
                try {
                    if (!this.isActive(response)) {
                        return;
                    }
                    if (invalidDemand != null) {
                        failure = invalidDemand;
                    }
                } finally {
                    lock.unlock();
                }
                if (failure == null) {
                    subscriber.onComplete();
                } else {
                    subscriber.onError(failure);
                }
            }

            private void awaitDemand(Future<?> response) throws IOException {
                try {
                    lock.lockInterruptibly();
                    try {
                        while (demand == 0 && invalidDemand == null && this.isActive(response)) {
                            changed.await();
                        }
                        if (invalidDemand != null || !this.isActive(response)) {
                            throw new IOException("The request body is no longer needed");
                        }
                        demand--;
                    } finally {
                        lock.unlock();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("Interrupted while sending the request body");
                }
            }
        }
    }
}
