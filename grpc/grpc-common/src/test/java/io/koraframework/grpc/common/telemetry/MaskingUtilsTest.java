package io.koraframework.grpc.common.telemetry;

import io.grpc.Metadata;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MaskingUtilsTest {

    private static final Metadata.Key<String> TEXT = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<byte[]> BINARY = Metadata.Key.of("token-bin", Metadata.BINARY_BYTE_MARSHALLER);

    @Test
    void masksOnlyListedHeaders() {
        var metadata = new Metadata();
        metadata.put(TEXT, "secret");
        metadata.put(BINARY, new byte[]{1, 2, 3});

        assertThat(MaskingUtils.toMaskedString(Set.of("authorization"), _ -> "***", metadata).lines())
            .containsExactlyInAnyOrder("authorization: ***", "token-bin: AQID");
        assertThat(MaskingUtils.toMaskedString(Set.of("token-bin"), _ -> "***", metadata).lines())
            .containsExactlyInAnyOrder("authorization: secret", "token-bin: ***");
    }

    @Test
    void writesEveryValueOfRepeatedHeader() {
        var metadata = new Metadata();
        metadata.put(TEXT, "first");
        metadata.put(TEXT, "second");

        assertThat(MaskingUtils.toMaskedString(Set.of(), _ -> "***", metadata)).isEqualTo("authorization: first\nauthorization: second");
    }
}
