package io.koraframework.http.client.jdk;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

/**
 * Raw h2c server for one connection. The first request after the upgrade is answered with a 307 and RST_STREAM(NO_ERROR)
 * once {@code redirectAfterBytes} of its body have arrived; the second one is read completely and answered with a 200.
 */
final class Http2RedirectServer implements AutoCloseable {
    static final int INITIAL_WINDOW = 65535;

    private static final int DATA = 0;
    private static final int HEADERS = 1;
    private static final int RST_STREAM = 3;
    private static final int SETTINGS = 4;
    private static final int WINDOW_UPDATE = 8;
    private static final int ACK = 1;
    private static final int END_STREAM = 1;
    private static final int END_HEADERS = 4;
    private static final byte[] STATUS_200 = {(byte) 0x88};

    final CountDownLatch targetRequested = new CountDownLatch(1);
    final CompletableFuture<byte[]> targetBody = new CompletableFuture<>();

    private final ServerSocket serverSocket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    private final int redirectAfterBytes;

    Http2RedirectServer(int redirectAfterBytes) throws IOException {
        this.redirectAfterBytes = redirectAfterBytes;
        Thread.ofVirtual().start(() -> {
            try {
                this.serve();
            } catch (IOException e) {
                targetBody.completeExceptionally(e);
            }
        });
    }

    String uri(String path) {
        return "http://127.0.0.1:" + serverSocket.getLocalPort() + path;
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
    }

    private void serve() throws IOException {
        try (var socket = serverSocket.accept();
             var in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
             var out = socket.getOutputStream()) {
            this.upgrade(in, out);
            var redirectStream = 0;
            var redirectBytes = 0;
            var body = new ByteArrayOutputStream();
            while (true) {
                var lengthAndType = in.readInt();
                var type = lengthAndType & 0xff;
                var flags = in.readUnsignedByte();
                var stream = in.readInt();
                var payload = in.readNBytes(lengthAndType >>> 8);
                if (type == SETTINGS && flags != ACK) {
                    writeFrame(out, SETTINGS, ACK, 0, new byte[0]);
                } else if (type == HEADERS && redirectStream == 0) {
                    redirectStream = stream;
                } else if (type == HEADERS) {
                    targetRequested.countDown();
                } else if (type == DATA && stream == redirectStream) {
                    var answered = redirectBytes >= redirectAfterBytes;
                    redirectBytes += payload.length;
                    if (!answered && redirectBytes >= redirectAfterBytes) {
                        writeFrame(out, WINDOW_UPDATE, 0, 0, intBytes(INITIAL_WINDOW));
                        writeFrame(out, HEADERS, END_STREAM | END_HEADERS, stream, redirectHeaders("/target"));
                        writeFrame(out, RST_STREAM, 0, stream, intBytes(0));
                    }
                } else if (type == DATA) {
                    body.write(payload);
                    if (flags == END_STREAM) {
                        targetBody.complete(body.toByteArray());
                        writeFrame(out, HEADERS, END_STREAM | END_HEADERS, stream, STATUS_200);
                    } else if (payload.length > 0) {
                        writeFrame(out, WINDOW_UPDATE, 0, 0, intBytes(payload.length));
                        writeFrame(out, WINDOW_UPDATE, 0, stream, intBytes(payload.length));
                    }
                }
            }
        }
    }

    private void upgrade(DataInputStream in, OutputStream out) throws IOException {
        var head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            head.append((char) in.readUnsignedByte());
        }
        out.write("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: h2c\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        writeFrame(out, SETTINGS, 0, 0, new byte[0]);
        in.readNBytes("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".length());
        writeFrame(out, HEADERS, END_STREAM | END_HEADERS, 1, STATUS_200);
    }

    private static byte[] redirectHeaders(String location) {
        var hpack = new ByteArrayOutputStream();
        hpack.writeBytes(new byte[]{0x08, 3, '3', '0', '7'});
        hpack.writeBytes(new byte[]{0x0f, 0x1f, (byte) location.length()});
        hpack.writeBytes(location.getBytes(StandardCharsets.US_ASCII));
        return hpack.toByteArray();
    }

    private static byte[] intBytes(int value) {
        return ByteBuffer.allocate(4).putInt(value).array();
    }

    private static void writeFrame(OutputStream out, int type, int flags, int stream, byte[] payload) throws IOException {
        var frame = ByteBuffer.allocate(9 + payload.length)
            .putInt(payload.length << 8 | type)
            .put((byte) flags)
            .putInt(stream)
            .put(payload);
        out.write(frame.array());
        out.flush();
    }
}
