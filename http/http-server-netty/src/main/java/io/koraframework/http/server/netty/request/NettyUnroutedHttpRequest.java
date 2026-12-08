package io.koraframework.http.server.netty.request;

import io.koraframework.http.common.body.*;
import io.koraframework.http.common.header.HttpHeaders;
import io.koraframework.http.server.common.router.*;
import io.koraframework.http.server.netty.body.*;
import io.koraframework.http.server.netty.buffer.*;
import io.netty.buffer.*;
import io.netty.handler.codec.http.*;
import io.netty.util.*;
import org.jspecify.annotations.*;

import java.io.*;
import java.lang.foreign.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;

public final class NettyUnroutedHttpRequest implements UnroutedHttpRequest, HttpBodyInput {

    private static final AsciiString X_FORWARDED_PROTO = AsciiString.cached("x-forwarded-proto");
    private static final ByteBuffer EMPTY_BYTE_BUFFER = ByteBuffer.allocate(0);

    private final HttpRequest nettyRequest;
    @Nullable
    private final AutoCloseable rawBody;
    private final int directToHeapThreshold;

    private final String method;
    private final String path;
    private final long startTime;
    @Nullable
    private Map<String, List<String>> queryParams;

    @Nullable
    private NettyHttpHeaders headers;
    @Nullable
    private InputStream inputStream;
    @Nullable
    private ByteBuffer cachedFullContent;
    @Nullable
    private ByteBuf retainedByteBuf;
    private boolean consumed;

    public NettyUnroutedHttpRequest(
        HttpRequest nettyRequest,
        @Nullable AutoCloseable rawBody,
        int directToHeapThreshold
    ) {
        this.nettyRequest = Objects.requireNonNull(nettyRequest, "nettyRequest");
        this.rawBody = rawBody;
        this.directToHeapThreshold = directToHeapThreshold;
        this.method = nettyRequest instanceof KoraHttpRequest koraReq
            ? koraReq.koraMethod()
            : nettyRequest.method().name();
        this.startTime = System.nanoTime();
        var uri = nettyRequest.uri();
        int qIdx = uri.indexOf('?');
        if (qIdx == -1) {
            this.path = uri.indexOf('%') == -1 ? uri : QueryStringDecoder.decodeComponent(uri);
            this.queryParams = Map.of();
        } else {
            var rawPath = uri.substring(0, qIdx);
            this.path = rawPath.indexOf('%') == -1 ? rawPath : QueryStringDecoder.decodeComponent(rawPath);
            if (qIdx == uri.length() - 1) {
                this.queryParams = Map.of();
            }
        }
    }

    @Override
    public String method() {
        return method;
    }

    @Override
    public String path() {
        return path;
    }

    @Override
    public String host() {
        String host = nettyRequest.headers().get(HttpHeaderNames.HOST);
        return host != null ? host : "localhost";
    }

    @Override
    public String scheme() {
        String forwardedProto = nettyRequest.headers().get(X_FORWARDED_PROTO);
        if (forwardedProto == null || "http".equalsIgnoreCase(forwardedProto)) {
            return "http";
        }
        if ("https".equalsIgnoreCase(forwardedProto)) {
            return "https";
        }
        return forwardedProto.toLowerCase(Locale.ROOT);
    }

    @Override
    public HttpHeaders headers() {
        var h = headers;
        if (h == null) {
            h = new NettyHttpHeaders(nettyRequest.headers());
            headers = h;
        }
        return h;
    }

    @Override
    public Map<String, List<String>> queryParams() {
        var params = queryParams;
        if (params == null) {
            var decoded = new QueryStringDecoder(nettyRequest.uri(), CharsetUtil.UTF_8, true, 1024).parameters();
            params = decoded.isEmpty() ? Map.of() : Collections.unmodifiableMap(decoded);
            queryParams = params;
        }
        return params;
    }

    @Override
    public HttpBodyInput body() {
        return this;
    }

    @Override
    public long requestStartTimeInNanos() {
        return startTime;
    }

    @Override
    public long contentLength() {
        if (rawBody instanceof KoraAvailableBody available) {
            return available.length();
        }
        if (nettyRequest instanceof KoraHttpRequest koraReq) {
            return koraReq.knownContentLength();
        }
        return HttpUtil.getContentLength(nettyRequest, -1L);
    }

    @Nullable
    @Override
    public String contentType() {
        return nettyRequest.headers().get(HttpHeaderNames.CONTENT_TYPE);
    }

    @Nullable
    @Override
    public ByteBuffer getFullContentIfAvailable() {
        return getFullContent0(false);
    }

    @Nullable
    @Override
    public ByteBuffer getBorrowedFullContentIfAvailable() {
        return getFullContent0(true);
    }

    @Nullable
    private ByteBuffer getFullContent0(boolean allowDirect) {
        if (cachedFullContent != null) {
            return cachedFullContent.duplicate();
        }
        if (rawBody == null) {
            consumed = true;
            if (nettyRequest instanceof KoraHttpRequest koraReq) {
                byte[] inline = koraReq.inlineBodyBytes();
                if (inline != null) {
                    var nioBuf = inline.length == 0 ? EMPTY_BYTE_BUFFER : ByteBuffer.wrap(inline);
                    cachedFullContent = nioBuf;
                    return nioBuf;
                }
            }
            cachedFullContent = EMPTY_BYTE_BUFFER;
            return EMPTY_BYTE_BUFFER;
        }
        if (rawBody instanceof KoraAvailableBody available && !consumed) {
            consumed = true;
            int len = (int) available.length();
            if (len == 0) {
                available.close();
                cachedFullContent = EMPTY_BYTE_BUFFER;
                return EMPTY_BYTE_BUFFER;
            }
            var buf = available.toByteBuf();
            ByteBuffer nioBuf;
            if (buf.hasArray()) {
                nioBuf = ByteBuffer.wrap(buf.array(), buf.arrayOffset() + buf.readerIndex(), len);
                retainedByteBuf = buf;
            } else if (!allowDirect && len <= directToHeapThreshold) {
                var bytes = new byte[len];
                copyBytes(buf, buf.readerIndex(), bytes, 0, len);
                buf.release();
                nioBuf = ByteBuffer.wrap(bytes);
            } else {
                nioBuf = buf.nioBuffer();
                retainedByteBuf = buf;
            }
            cachedFullContent = nioBuf;
            return nioBuf;
        }
        return null;
    }

    @Override
    public ReadResult readAllBytes(byte[] initialBuffer) throws IOException {
        if (rawBody == null) {
            consumed = true;
            if (nettyRequest instanceof KoraHttpRequest koraReq) {
                byte[] inline = koraReq.inlineBodyBytes();
                if (inline != null && inline.length > 0) {
                    return new ReadResult(inline, inline.length);
                }
            }
            return new ReadResult(initialBuffer, 0);
        }
        if (rawBody instanceof KoraAvailableBody available && !consumed) {
            consumed = true;
            int len = (int) available.length();
            if (len == 0) {
                return new ReadResult(initialBuffer, 0);
            }
            var target = len <= initialBuffer.length ? initialBuffer : new byte[len];
            var buf = available.toByteBuf();
            try {
                copyBytes(buf, buf.readerIndex(), target, 0, len);
                return new ReadResult(target, len);
            } finally {
                buf.release();
            }
        }
        return HttpBodyInput.super.readAllBytes(initialBuffer);
    }

    @Override
    public InputStream asInputStream() {
        var is = inputStream;
        if (is != null) {
            return is;
        }
        consumed = true;
        var body = rawBody;
        if (body == null) {
            if (nettyRequest instanceof KoraHttpRequest koraReq && koraReq.inlineBodyBytes() != null) {
                is = new ByteArrayInputStream(koraReq.inlineBodyBytes());
            } else {
                is = InputStream.nullInputStream();
            }
        } else if (body instanceof KoraAvailableBody available) {
            is = available.toInputStream();
        } else if (body instanceof KoraStreamingNettyBody streaming) {
            is = new FlowInputStream(streaming);
        } else {
            throw new IllegalArgumentException("Unsupported body type: " + body.getClass());
        }
        inputStream = is;
        return is;
    }

    private static void copyBytes(ByteBuf buf, int srcIdx, byte[] dst, int dstIdx, int length) {
        if (length == 0) {
            return;
        }
        if (buf.hasMemoryAddress()) {
            MemorySegment.copy(
                MemorySegment.ofAddress(buf.memoryAddress() + srcIdx).reinterpret(length),
                ValueLayout.JAVA_BYTE,
                0L,
                dst,
                dstIdx,
                length
            );
        } else {
            buf.getBytes(srcIdx, dst, dstIdx, length);
        }
    }

    @Override
    public void close() {
        if (retainedByteBuf != null) {
            retainedByteBuf.release();
            retainedByteBuf = null;
        }
        if (inputStream != null) {
            try {
                inputStream.close();
            } catch (Exception ignored) {
            }
        }
        if (rawBody != null) {
            try {
                rawBody.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public String toString() {
        return nettyRequest.toString();
    }

    private static final class FlowInputStream extends InputStream implements Flow.Subscriber<KoraReadBuffer> {
        private static final Object COMPLETE_MARKER = new Object();

        private final KoraStreamingNettyBody publisher;
        private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        private volatile Flow.@Nullable Subscription subscription;
        @Nullable
        private KoraReadBuffer currentBuffer;
        @Nullable
        private InputStream currentStream;
        private boolean finished;
        private volatile boolean closed;

        private static final int DEMAND_BATCH = 4;
        private static final int REFILL_THRESHOLD = 2;
        private int unconsumedRequested;

        FlowInputStream(KoraStreamingNettyBody publisher) {
            this.publisher = publisher;
            publisher.subscribe(this);
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            if (closed) {
                subscription.cancel();
            } else {
                unconsumedRequested = DEMAND_BATCH;
                subscription.request(DEMAND_BATCH);
            }
        }

        @Override
        public void onNext(KoraReadBuffer item) {
            if (closed) {
                item.close();
                return;
            }
            queue.offer(item);
        }

        @Override
        public void onError(Throwable throwable) {
            queue.offer(throwable);
        }

        @Override
        public void onComplete() {
            queue.offer(COMPLETE_MARKER);
        }

        private boolean ensureCurrentStream() throws IOException {
            if (finished) {
                return false;
            }
            if (currentStream != null) {
                return true;
            }
            Object next;
            try {
                next = queue.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                close();
                throw new InterruptedIOException("Interrupted while reading request body");
            }

            if (next == COMPLETE_MARKER) {
                finished = true;
                return false;
            }
            if (next instanceof Throwable t) {
                finished = true;
                throw t instanceof IOException io ? io : new IOException("Request body stream failed", t);
            }

            var buf = (KoraReadBuffer) next;
            currentBuffer = buf;
            currentStream = buf.toInputStream();
            return true;
        }

        private void releaseCurrentAndRequestMore() {
            if (currentStream != null) {
                try {
                    currentStream.close();
                } catch (IOException ignored) {
                }
                currentStream = null;
            }
            if (currentBuffer != null) {
                currentBuffer.close();
                currentBuffer = null;
            }
            if (--unconsumedRequested <= REFILL_THRESHOLD) {
                int toRequest = DEMAND_BATCH - unconsumedRequested;
                var sub = subscription;
                if (sub != null && !closed && !finished && toRequest > 0) {
                    unconsumedRequested += toRequest;
                    sub.request(toRequest);
                }
            }
        }

        @Override
        public int read() throws IOException {
            while (ensureCurrentStream()) {
                int b = Objects.requireNonNull(currentStream).read();
                if (b != -1) {
                    return b;
                }
                releaseCurrentAndRequestMore();
            }
            return -1;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            Objects.checkFromIndexSize(off, len, b.length);
            if (len == 0) {
                return 0;
            }
            while (ensureCurrentStream()) {
                int read = Objects.requireNonNull(currentStream).read(b, off, len);
                if (read != -1) {
                    return read;
                }
                releaseCurrentAndRequestMore();
            }
            return -1;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            var sub = subscription;
            if (sub != null) {
                sub.cancel();
            }
            releaseCurrentAndRequestMore();
            Object item;
            while ((item = queue.poll()) != null) {
                if (item instanceof KoraReadBuffer rb) {
                    rb.close();
                }
            }
            publisher.close();
        }
    }
}
