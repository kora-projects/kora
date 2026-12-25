package io.koraframework.http.server.common.request;

final class PathParameterDecoder {

    private PathParameterDecoder() {}

    // The server leaves only %2F, %2f (slash), %5C, %5c (backslash) and %25 (percent) encoded in a path, decode them once
    static String decode(String pathValue) {
        var encodedSymbolIndex = pathValue.indexOf('%');
        if (encodedSymbolIndex == -1) {
            return pathValue;
        }

        var lastEncodedSymbolIndex = 0;
        var builder = new StringBuilder(pathValue.length());
        var lengthLimit = pathValue.length() - 2;
        while (encodedSymbolIndex != -1 && encodedSymbolIndex < lengthLimit) {
            var decoded = decodeEscape(pathValue.charAt(encodedSymbolIndex + 1), pathValue.charAt(encodedSymbolIndex + 2));
            if (decoded != 0) {
                builder.append(pathValue, lastEncodedSymbolIndex, encodedSymbolIndex).append(decoded);
                lastEncodedSymbolIndex = encodedSymbolIndex + 3;
                encodedSymbolIndex = pathValue.indexOf('%', lastEncodedSymbolIndex);
            } else {
                encodedSymbolIndex = pathValue.indexOf('%', encodedSymbolIndex + 1);
            }
        }

        if (lastEncodedSymbolIndex == 0) {
            return pathValue;
        }
        builder.append(pathValue, lastEncodedSymbolIndex, pathValue.length());
        return builder.toString();
    }

    private static char decodeEscape(char high, char low) {
        if (high == '5') {
            return low == 'C' || low == 'c' ? '\\' : 0;
        }
        if (high != '2') {
            return 0;
        }
        return switch (low) {
            case 'F', 'f' -> '/';
            case '5' -> '%';
            default -> 0;
        };
    }
}
