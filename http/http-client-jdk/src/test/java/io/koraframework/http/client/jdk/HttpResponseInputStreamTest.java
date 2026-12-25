package io.koraframework.http.client.jdk;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HttpResponseInputStreamTest {

    @Test
    void interruptedReadReturnsDataAndKeepsInterruptStatus() throws Exception {
        var stream = new HttpResponseInputStream();
        stream.onNext(List.of(ByteBuffer.wrap(new byte[]{1})));

        Thread.currentThread().interrupt();
        try {
            assertThat(stream.read()).isEqualTo(1);
            assertThat(Thread.interrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
