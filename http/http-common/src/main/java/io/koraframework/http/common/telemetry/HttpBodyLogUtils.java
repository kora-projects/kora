package io.koraframework.http.common.telemetry;

import org.jspecify.annotations.Nullable;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class HttpBodyLogUtils {

    private HttpBodyLogUtils() { }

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
            } catch (Exception e) {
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
}
