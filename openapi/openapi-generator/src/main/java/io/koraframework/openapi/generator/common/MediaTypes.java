package io.koraframework.openapi.generator.common;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.openapitools.codegen.CodegenMediaType;
import org.openapitools.codegen.CodegenParameter;
import org.openapitools.codegen.CodegenResponse;

import java.util.Locale;
import java.util.Map;

@NullMarked
public final class MediaTypes {

    private MediaTypes() {}

    public static boolean isContentJson(CodegenParameter parameter) {
        return parameter.containerType != null && isJsonMediaType(parameter.containerType)
            || isContentJson(parameter.getContent());
    }

    public static boolean isContentJson(@Nullable Map<String, CodegenMediaType> content) {
        if (content == null) {
            return false;
        }

        // the same rule as for a form part: application/json, text/json and the `+json` suffix
        return content.keySet().stream().anyMatch(MediaTypes::isJsonMediaType);
    }

    /**
     * @return true for {@code application/json}, {@code text/json} and a type with the {@code +json} structured syntax suffix (RFC 6839)
     */
    public static boolean isJsonMediaType(String mediaType) {
        var type = withoutParameters(mediaType);
        return type.equals("application/json") || type.equals("text/json") || type.endsWith("+json");
    }

    static String withoutParameters(String mediaType) {
        var parametersStart = mediaType.indexOf(';');
        return (parametersStart < 0 ? mediaType : mediaType.substring(0, parametersStart)).trim().toLowerCase(Locale.ROOT);
    }

    /**
     * @return the request body's content type when it is a non-JSON, non-model binary or string body declared with a
     * content type other than the implicit default ({@code application/octet-stream} for binary, {@code text/plain}
     * for string), or {@code null} when the default/generic mapper is sufficient.
     */
    @Nullable
    public static String customBodyContentType(@Nullable CodegenParameter bodyParam) {
        if (bodyParam == null || bodyParam.isModel) {
            return null;
        }
        if (bodyParam.isBinary) {
            return nonDefaultContentType(bodyParam.getContent(), "application/octet-stream");
        }
        if (bodyParam.isString && !isContentJson(bodyParam)) {
            return nonDefaultContentType(bodyParam.getContent(), "text/plain");
        }
        return null;
    }

    /**
     * @return the response's content type when it is a non-JSON, non-binary string response declared with a content
     * type other than the implicit default ({@code text/plain}), or {@code null} otherwise. Binary responses already
     * carry their content type from {@link CodegenResponse#getContent()} directly.
     */
    @Nullable
    public static String customResponseContentType(CodegenResponse response) {
        if (response.isBinary || response.dataType == null) {
            return null;
        }
        if (response.isString && !isContentJson(response.getContent())) {
            return nonDefaultContentType(response.getContent(), "text/plain");
        }
        return null;
    }

    @Nullable
    private static String nonDefaultContentType(@Nullable Map<String, CodegenMediaType> content, String defaultContentType) {
        var contentType = (content == null || content.isEmpty()) ? defaultContentType : content.keySet().iterator().next();
        return defaultContentType.equals(contentType) ? null : contentType;
    }
}
