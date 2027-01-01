package io.koraframework.http.server.common.request;

import org.jspecify.annotations.Nullable;
import io.koraframework.http.common.cookie.Cookie;
import io.koraframework.http.server.common.response.HttpServerResponseException;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Function;

public final class HttpRequestHandlerUtils {

    private HttpRequestHandlerUtils() {}

    private static <T> T required(@Nullable T value, String source, String name) {
        if (value == null) {
            throw HttpServerResponseException.of(400, "%s '%s' is required".formatted(source, name));
        }
        return value;
    }

    @Nullable
    private static String firstValueNullable(@Nullable List<String> values, String source, String name) {
        if (values == null || values.isEmpty()) {
            return null;
        }

        var first = values.iterator().next().strip();
        if (first.isEmpty()) {
            throw HttpServerResponseException.of(400, "%s '%s' has invalid blank string value".formatted(source, name));
        }
        return first;
    }

    private static <T> T parseValue(String value, Object reported, String source, String name, Function<String, T> parser) {
        try {
            return parser.apply(value);
        } catch (IllegalArgumentException e) {
            throw HttpServerResponseException.of(400, "%s '%s' has invalid value: %s".formatted(source, name, reported));
        }
    }

    @Nullable
    private static <T> T parseFirstNullable(@Nullable List<String> values, String source, String name, Function<String, T> parser) {
        var first = firstValueNullable(values, source, name);
        if (first == null) {
            return null;
        }
        return parseValue(first, first, source, name, parser);
    }

    private static boolean parseBoolean(String value) {
        if ("true".equalsIgnoreCase(value)) {
            return true;
        } else if ("false".equalsIgnoreCase(value)) {
            return false;
        } else {
            throw new IllegalArgumentException();
        }
    }

    @Nullable
    private static <T> List<T> toListNullable(@Nullable Collection<String> values, BiConsumer<Collection<String>, Collection<T>> reader) {
        if (values == null) {
            return null;
        } else if (values.isEmpty()) {
            return List.of();
        }

        var result = new ArrayList<T>(values.size());
        reader.accept(values, result);
        return Collections.unmodifiableList(result);
    }

    @Nullable
    private static <T> Set<T> toSetNullable(@Nullable Collection<String> values, BiConsumer<Collection<String>, Collection<T>> reader) {
        if (values == null) {
            return null;
        } else if (values.isEmpty()) {
            return Set.of();
        }

        var result = new LinkedHashSet<T>(calculateHashSetCapacity(values.size()));
        reader.accept(values, result);
        return Collections.unmodifiableSet(result);
    }

    @Nullable
    private static <T> List<T> parseHeaderListNullable(HttpServerRequest request, String name, Function<String, T> parser) {
        return toListNullable(request.headers().getAll(name), (values, result) -> HeaderValues.parse(values, name, parser, result));
    }

    @Nullable
    private static <T> Set<T> parseHeaderSetNullable(HttpServerRequest request, String name, Function<String, T> parser) {
        return toSetNullable(request.headers().getAll(name), (values, result) -> HeaderValues.parse(values, name, parser, result));
    }

    @Nullable
    private static <T> List<T> parseQueryListNullable(HttpServerRequest request, String name, Function<String, T> parser) {
        var params = request.queryParams().get(name);
        if (params == null) {
            return null;
        } else if (params.isEmpty()) {
            return List.of();
        }

        var result = new ArrayList<T>(params.size());
        QueryParameterValues.parse(params, name, parser, result);
        return result;
    }

    @Nullable
    private static <T> Set<T> parseQuerySetNullable(HttpServerRequest request, String name, Function<String, T> parser) {
        return toSetNullable(request.queryParams().get(name), (values, result) -> QueryParameterValues.parse(values, name, parser, result));
    }

    private static int calculateHashSetCapacity(int size) {
        return Math.max((int) (size / 0.75f) + 1, 16);
    }

    /*
     * Path: String, UUID, Integer, Long, Double
     */
    public static String parsePathString(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = required(request.pathParams().get(name), "Path parameter", name);
        return decodePathString(param);
    }

    // The server leaves only %2F, %2f (slash), %5C, %5c (backslash) and %25 (percent) encoded in a path, decode them once
    private static String decodePathString(String pathValue) {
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

    public static UUID parsePathUuid(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = required(request.pathParams().get(name), "Path parameter", name);
        try {
            return UUID.fromString(param);
        } catch (IllegalArgumentException e) {
            throw HttpServerResponseException.of(400, "Path parameter '%s' has invalid value: %s".formatted(name, param));
        }
    }

    public static int parsePathInteger(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = required(request.pathParams().get(name), "Path parameter", name);
        try {
            return Integer.parseInt(param);
        } catch (NumberFormatException e) {
            throw HttpServerResponseException.of(400, "Path parameter '%s' has invalid value: %s".formatted(name, param));
        }
    }

    public static long parsePathLong(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = required(request.pathParams().get(name), "Path parameter", name);
        try {
            return Long.parseLong(param);
        } catch (NumberFormatException e) {
            throw HttpServerResponseException.of(400, "Path parameter '%s' has invalid value: %s".formatted(name, param));
        }
    }

    public static double parsePathDouble(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = required(request.pathParams().get(name), "Path parameter", name);
        try {
            return Double.parseDouble(param);
        } catch (NumberFormatException e) {
            throw HttpServerResponseException.of(400, "Path parameter '%s' has invalid value: %s".formatted(name, param));
        }
    }

    public static boolean parsePathBoolean(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = required(request.pathParams().get(name), "Path parameter", name);
        if ("true".equalsIgnoreCase(param)) {
            return true;
        } else if ("false".equalsIgnoreCase(param)) {
            return false;
        } else {
            throw HttpServerResponseException.of(400, "Path parameter '%s' has invalid value: %s".formatted(name, param));
        }
    }

    /*
     * Headers: String, Integer, Long, Double, BigInteger, BigDecimal, UUID
     */
    public static String parseHeaderString(HttpServerRequest request, String name) throws HttpServerResponseException {
        var result = required(request.headers().getAll(name), "Header", name);
        return String.join(", ", result);
    }

    @Nullable
    public static String parseHeaderStringNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        var result = request.headers().getAll(name);
        if (result == null || result.isEmpty()) {
            return null;
        }
        return String.join(", ", result);
    }

    public static List<String> parseHeaderStringList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderStringListNullable(request, name), "Header", name);
    }

    @Nullable
    public static List<String> parseHeaderStringListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return toListNullable(request.headers().getAll(name), HeaderValues::addNotBlank);
    }

    public static Set<String> parseHeaderStringSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderStringSetNullable(request, name), "Header", name);
    }

    @Nullable
    public static Set<String> parseHeaderStringSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return toSetNullable(request.headers().getAll(name), HeaderValues::addNotBlank);
    }

    public static int parseHeaderInteger(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderIntegerNullable(request, name), "Header", name);
    }

    @Nullable
    public static Integer parseHeaderIntegerNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseFirstNullable(request.headers().getAll(name), "Header", name, Integer::valueOf);
    }

    public static List<Integer> parseHeaderIntegerList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderIntegerListNullable(request, name), "Header", name);
    }

    @Nullable
    public static List<Integer> parseHeaderIntegerListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseHeaderListNullable(request, name, Integer::valueOf);
    }

    public static Set<Integer> parseHeaderIntegerSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderIntegerSetNullable(request, name), "Header", name);
    }

    @Nullable
    public static Set<Integer> parseHeaderIntegerSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseHeaderSetNullable(request, name, Integer::valueOf);
    }

    public static long parseHeaderLong(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderLongNullable(request, name), "Header", name);
    }

    @Nullable
    public static Long parseHeaderLongNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseFirstNullable(request.headers().getAll(name), "Header", name, Long::valueOf);
    }

    public static List<Long> parseHeaderLongList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderLongListNullable(request, name), "Header", name);
    }

    @Nullable
    public static List<Long> parseHeaderLongListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseHeaderListNullable(request, name, Long::valueOf);
    }

    public static Set<Long> parseHeaderLongSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderLongSetNullable(request, name), "Header", name);
    }

    @Nullable
    public static Set<Long> parseHeaderLongSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseHeaderSetNullable(request, name, Long::valueOf);
    }

    public static double parseHeaderDouble(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderDoubleNullable(request, name), "Header", name);
    }

    @Nullable
    public static Double parseHeaderDoubleNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseFirstNullable(request.headers().getAll(name), "Header", name, Double::valueOf);
    }

    public static List<Double> parseHeaderDoubleList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderDoubleListNullable(request, name), "Header", name);
    }

    @Nullable
    public static List<Double> parseHeaderDoubleListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseHeaderListNullable(request, name, Double::valueOf);
    }

    public static Set<Double> parseHeaderDoubleSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderDoubleSetNullable(request, name), "Header", name);
    }

    @Nullable
    public static Set<Double> parseHeaderDoubleSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseHeaderSetNullable(request, name, Double::valueOf);
    }

    public static UUID parseHeaderUuid(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderUuidNullable(request, name), "Header", name);
    }

    @Nullable
    public static UUID parseHeaderUuidNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseFirstNullable(request.headers().getAll(name), "Header", name, UUID::fromString);
    }

    public static List<UUID> parseHeaderUuidList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderUuidListNullable(request, name), "Header", name);
    }

    @Nullable
    public static List<UUID> parseHeaderUuidListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseHeaderListNullable(request, name, UUID::fromString);
    }

    public static Set<UUID> parseHeaderUuidSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseHeaderUuidSetNullable(request, name), "Header", name);
    }

    @Nullable
    public static Set<UUID> parseHeaderUuidSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseHeaderSetNullable(request, name, UUID::fromString);
    }

    public static <T> List<T> parseHeaderSomeList(HttpServerRequest request, String name, HttpServerParameterReader<T> mapping) throws HttpServerResponseException {
        return required(parseHeaderSomeListNullable(request, name, mapping), "Header", name);
    }

    @Nullable
    public static <T> List<T> parseHeaderSomeListNullable(HttpServerRequest request, String name, HttpServerParameterReader<T> mapping) throws HttpServerResponseException {
        return toListNullable(request.headers().getAll(name), (values, result) -> HeaderValues.read(values, name, mapping, result));
    }

    public static <T> Set<T> parseHeaderSomeSet(HttpServerRequest request, String name, HttpServerParameterReader<T> mapping) throws HttpServerResponseException {
        return required(parseHeaderSomeSetNullable(request, name, mapping), "Header", name);
    }

    @Nullable
    public static <T> Set<T> parseHeaderSomeSetNullable(HttpServerRequest request, String name, HttpServerParameterReader<T> mapping) throws HttpServerResponseException {
        return toSetNullable(request.headers().getAll(name), (values, result) -> HeaderValues.read(values, name, mapping, result));
    }

    /*
     * Query: String, Integer, Long, Double, Boolean, UUID
     */
    public static UUID parseQueryUuid(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryUuidNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static UUID parseQueryUuidNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = request.queryParams().get(name);
        var first = firstValueNullable(param, "Query parameter", name);
        if (first == null) {
            return null;
        }
        return parseValue(first, param, "Query parameter", name, UUID::fromString);
    }

    public static String parseQueryString(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryStringNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static String parseQueryStringNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = request.queryParams().get(name);
        if (param == null || param.isEmpty()) {
            return null;
        }

        return param.iterator().next();
    }

    public static int parseQueryInteger(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryIntegerNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Integer parseQueryIntegerNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseFirstNullable(request.queryParams().get(name), "Query parameter", name, Integer::valueOf);
    }

    public static long parseQueryLong(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryLongNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Long parseQueryLongNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseFirstNullable(request.queryParams().get(name), "Query parameter", name, Long::valueOf);
    }

    public static boolean parseQueryBoolean(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryBooleanNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Boolean parseQueryBooleanNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        var param = request.queryParams().get(name);
        var first = firstValueNullable(param, "Query parameter", name);
        if (first == null) {
            return null;
        }
        return parseValue(first, param, "Query parameter", name, HttpRequestHandlerUtils::parseBoolean);
    }

    public static double parseQueryDouble(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryDoubleNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Double parseQueryDoubleNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseFirstNullable(request.queryParams().get(name), "Query parameter", name, Double::valueOf);
    }

    /*
     * Query: List<String>, List<Integer>, List<Long>, List<Double>, List<Boolean>, List<UUID>
     */
    public static List<Integer> parseQueryIntegerList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryIntegerListNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static List<Integer> parseQueryIntegerListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQueryListNullable(request, name, Integer::valueOf);
    }

    public static List<UUID> parseQueryUuidList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryUuidListNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static List<UUID> parseQueryUuidListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQueryListNullable(request, name, UUID::fromString);
    }

    public static List<String> parseQueryStringList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryStringListNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static List<String> parseQueryStringListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        var params = request.queryParams().get(name);
        if (params == null) {
            return null;
        } else if (params.isEmpty()) {
            return List.of();
        }

        return Collections.unmodifiableList(params);
    }

    public static List<Long> parseQueryLongList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryLongListNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static List<Long> parseQueryLongListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQueryListNullable(request, name, Long::valueOf);
    }

    public static List<Double> parseQueryDoubleList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryDoubleListNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static List<Double> parseQueryDoubleListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQueryListNullable(request, name, Double::valueOf);
    }

    public static List<Boolean> parseQueryBooleanList(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryBooleanListNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static List<Boolean> parseQueryBooleanListNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQueryListNullable(request, name, HttpRequestHandlerUtils::parseBoolean);
    }

    public static Set<Integer> parseQueryIntegerSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryIntegerSetNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Set<Integer> parseQueryIntegerSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQuerySetNullable(request, name, Integer::valueOf);
    }

    public static Set<UUID> parseQueryUuidSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryUuidSetNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Set<UUID> parseQueryUuidSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQuerySetNullable(request, name, UUID::fromString);
    }

    public static Set<String> parseQueryStringSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryStringSetNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Set<String> parseQueryStringSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        var params = request.queryParams().get(name);
        if (params == null) {
            return null;
        } else if (params.isEmpty()) {
            return Set.of();
        }

        var result = new LinkedHashSet<String>(calculateHashSetCapacity(params.size()));
        for (var str : params) {
            if (str != null) {
                result.add(str);
            }
        }

        return Collections.unmodifiableSet(result);
    }

    public static Set<Long> parseQueryLongSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryLongSetNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Set<Long> parseQueryLongSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQuerySetNullable(request, name, Long::valueOf);
    }

    public static Set<Double> parseQueryDoubleSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryDoubleSetNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Set<Double> parseQueryDoubleSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQuerySetNullable(request, name, Double::valueOf);
    }

    public static Set<Boolean> parseQueryBooleanSet(HttpServerRequest request, String name) throws HttpServerResponseException {
        return required(parseQueryBooleanSetNullable(request, name), "Query parameter", name);
    }

    @Nullable
    public static Set<Boolean> parseQueryBooleanSetNullable(HttpServerRequest request, String name) throws HttpServerResponseException {
        return parseQuerySetNullable(request, name, HttpRequestHandlerUtils::parseBoolean);
    }

    public static <T> List<T> parseQuerySomeList(HttpServerRequest request, String name, HttpServerParameterReader<T> mapping) throws HttpServerResponseException {
        return required(parseQuerySomeListNullable(request, name, mapping), "Query parameter", name);
    }

    @Nullable
    public static <T> List<T> parseQuerySomeListNullable(HttpServerRequest request, String name, HttpServerParameterReader<T> mapping) throws HttpServerResponseException {
        return toListNullable(request.queryParams().get(name), (values, result) -> QueryParameterValues.read(values, name, mapping, result));
    }

    public static <T> Set<T> parseQuerySomeSet(HttpServerRequest request, String name, HttpServerParameterReader<T> mapping) throws HttpServerResponseException {
        return required(parseQuerySomeSetNullable(request, name, mapping), "Query parameter", name);
    }

    @Nullable
    public static <T> Set<T> parseQuerySomeSetNullable(HttpServerRequest request, String name, HttpServerParameterReader<T> mapping) throws HttpServerResponseException {
        return toSetNullable(request.queryParams().get(name), (values, result) -> QueryParameterValues.read(values, name, mapping, result));
    }

    // cookies
    @Nullable
    public static Cookie parseCookieNullable(HttpServerRequest request, String name) {
        var cookies = request.cookies();
        for (var cookie : cookies) {
            if (Objects.equals(cookie.name(), name)) {
                return cookie;
            }
        }
        return null;
    }

    public static Cookie parseCookie(HttpServerRequest request, String name) {
        return required(parseCookieNullable(request, name), "Cookie", name);
    }

    @Nullable
    public static String parseCookieStringNullable(HttpServerRequest request, String name) {
        var cookie = parseCookieNullable(request, name);
        if (cookie != null) {
            return cookie.value();
        }
        return null;
    }

    public static String parseCookieString(HttpServerRequest request, String name) {
        return required(parseCookieStringNullable(request, name), "Cookie", name);
    }
}
