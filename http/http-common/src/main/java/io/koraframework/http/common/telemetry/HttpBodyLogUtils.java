package io.koraframework.http.common.telemetry;

import io.koraframework.logging.common.masking.raw.DataMasker;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class HttpBodyLogUtils {

    private HttpBodyLogUtils() { }

    @Nullable
    public static String toText(ByteBuffer body, Charset charset, @Nullable DataMasker dataMasker) {
        if (dataMasker != null) {
            var content = new byte[body.remaining()];
            body.get(content);
            return dataMasker.mask(content, charset);
        }

        try {
            return charset
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .replaceWith("?")
                .decode(body)
                .toString();
        } catch (CharacterCodingException ignored) {
            return null;
        }
    }

    @Nullable
    public static Charset detectCharset(@Nullable String contentType) {
        if (contentType == null) {
            return null;
        }

        contentType = contentType.toLowerCase(Locale.ROOT);

        var split = contentType.split("; ?charset=", 2);
        if (split.length == 2) {
            try {
                var charsetName = split[1].strip();
                int end = charsetName.indexOf(';');
                if (end != -1) {
                    charsetName = charsetName.substring(0, end);
                }
                if (charsetName.startsWith("\"") && charsetName.endsWith("\"")) {
                    charsetName = charsetName.substring(1, charsetName.length() - 1);
                }

                return Charset.forName(charsetName);
            } catch (Exception ignored) {
                return null;
            }
        }

        var mimeType = split[0].strip();
        if (mimeType.startsWith("text/")
            || mimeType.endsWith("/json")
            || mimeType.endsWith("+json")
            || mimeType.endsWith("/xml")
            || mimeType.endsWith("+xml")) {
            return StandardCharsets.UTF_8;
        }

        if (mimeType.contains("application/x-www-form-urlencoded")) {
            return StandardCharsets.US_ASCII;
        }
        return null;
    }

    @Nullable
    public static String detectFormat(@Nullable String contentType) {
        if (contentType == null) {
            return null;
        }
        var mimeType = contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (mimeType.equals("application/x-www-form-urlencoded")) {
            return "form-urlencoded";
        }
        if (mimeType.endsWith("/json") || mimeType.endsWith("+json")) {
            return "json";
        }
        if (mimeType.endsWith("/xml") || mimeType.endsWith("+xml")) {
            return "xml";
        }
        return null;
    }
}
