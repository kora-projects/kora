package io.koraframework.http.client.annotation.processor;

import io.koraframework.annotation.processor.common.NameUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;

public class HttpClientUtils {
    /**
     * Simple name prefix of the nested dependency holders of a client implementation with too many dependencies for one constructor
     */
    public static final String DEPENDENCIES_HOLDER_PREFIX = "Dependencies";

    public static String clientName(TypeElement httpClientType) {
        return NameUtils.generatedType(httpClientType, "ClientImpl");
    }

    public static String configName(TypeElement httpClientType) {
        return NameUtils.generatedType(httpClientType, "Config");
    }

    public static String moduleName(TypeElement httpClientType) {
        return NameUtils.generatedType(httpClientType, "Module");
    }

    static TypeMirror mapValueType(DeclaredType mapType, String annotation, ExecutableElement method) {
        var keyType = mapType.getTypeArguments().get(0);
        if (!String.class.getCanonicalName().equals(keyType.toString())) {
            throw new ProcessingErrorException(mapKeyError(annotation, keyType.toString()), method);
        }
        return mapType.getTypeArguments().get(1);
    }

    private static String mapKeyError(String annotation, String keyType) {
        return """
            %s map parameter has unsupported key type:
              %s

            Problem:
              HTTP query, header, and cookie maps use map keys as HTTP names, so keys must be String.

            Hint:
              The map value type may be converted, but the key is used directly as the query/header/cookie name.

            Fix:
              Change the parameter type to Map<String, T>, or use separate annotated parameters for non-string keys.
            """.formatted(annotation, keyType);
    }
}
