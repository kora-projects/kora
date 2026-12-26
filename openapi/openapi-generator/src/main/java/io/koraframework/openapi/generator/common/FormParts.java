package io.koraframework.openapi.generator.common;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.CodegenOperation;
import org.openapitools.codegen.CodegenParameter;
import org.openapitools.codegen.model.ModelsMap;

import java.util.Map;

@NullMarked
public final class FormParts {

    /**
     * Explicit {@code encoding.explode} of a url-encoded form field: the parsed parameter can't tell an absent value from {@code false}
     */
    public static final String FORM_EXPLODE_EXTENSION = "x-kora-form-explode";

    private FormParts() {}

    /**
     * @return true for a model, map or free-form object form part, or an array of them: such a part has no plain text form
     */
    public static boolean isStructuredFormPart(CodegenParameter p) {
        if (p.isArray) {
            // each element of an array part is converted on its own
            return p.items != null && (p.items.isModel || p.items.isMap || p.items.isFreeFormObject || p.items.isArray);
        }
        return p.isModel || p.isMap || p.isFreeFormObject;
    }

    /**
     * @return the delimiter an array field of a url-encoded form is joined with ({@code explode: false}),
     * or {@code null} when each value is a field of its own. {@code explode} defaults to true for the {@code form} style only
     */
    @Nullable
    public static String urlEncodedArrayDelimiter(CodegenParameter p) {
        var style = p.style == null ? "form" : p.style;
        var explode = p.vendorExtensions.get(FORM_EXPLODE_EXTENSION) instanceof Boolean explicit ? explicit : style.equals("form");
        if (explode) {
            return null;
        }
        return switch (style) {
            case "spaceDelimited" -> " ";
            case "pipeDelimited" -> "|";
            default -> ",";
        };
    }

    /**
     * @return the content type a form part is sent with: the declared {@code encoding.contentType} (a JSON one is preferred
     * when a list is declared), {@code application/json} for a structured part without an encoding, or {@code null} for a plain text part
     */
    @Nullable
    public static String formPartContentType(CodegenParameter p) {
        if (p.contentType != null && !p.contentType.isBlank()) {
            var contentTypes = p.contentType.split(",");
            for (var contentType : contentTypes) {
                if (MediaTypes.isJsonMediaType(contentType)) {
                    return contentType.trim();
                }
            }
            return contentTypes[0].trim();
        }
        if (MediaTypes.isContentJson(p) || isStructuredFormPart(p)) {
            return "application/json";
        }
        return null;
    }

    /**
     * @return true when a form part is {@code application/json} or {@code text/json}, so it is converted with the {@code @Json} tagged converter
     */
    public static boolean isJsonFormPart(CodegenParameter p) {
        var contentType = formPartContentType(p);
        if (contentType == null) {
            return false;
        }
        var type = MediaTypes.withoutParameters(contentType);
        return type.equals("application/json") || type.equals("text/json");
    }

    /**
     * @return the name of the {@code ApiFormPartsModule} tag class of a form part converter, or {@code null} when the part has no tag of its own.
     * A part gets the tag of its media type when the type is JSON-like ({@code +json}) or when a structured part declares a non-JSON type
     */
    @Nullable
    public static String formPartTag(CodegenParameter p) {
        var contentType = formPartContentType(p);
        if (contentType == null || isJsonFormPart(p)) {
            return null;
        }
        if (!MediaTypes.isJsonMediaType(contentType) && !isStructuredFormPart(p)) {
            // a scalar part with a declared text type is converted with a stock converter
            return null;
        }
        var tag = new StringBuilder();
        for (var word : MediaTypes.withoutParameters(contentType).split("[^a-z0-9]+")) {
            if (!word.isEmpty()) {
                tag.append(Character.toUpperCase(word.charAt(0))).append(word, 1, word.length());
            }
        }
        return tag.toString();
    }

    /**
     * @return true when {@code ApiFormPartsModule} provides a default converter with the part's tag: a JSON-like type is converted as JSON,
     * while a converter of any other type has to be provided by an application
     */
    public static boolean hasDefaultFormPartConverter(CodegenParameter p) {
        var contentType = formPartContentType(p);
        return formPartTag(p) != null && contentType != null && MediaTypes.isJsonMediaType(contentType);
    }

    /**
     * @return true when a non-binary form part declares a JSON media type, so it is converted as JSON whatever its type is, a string too
     */
    public static boolean isJsonTypedFormPart(CodegenParameter p) {
        var contentType = formPartContentType(p);
        if (contentType == null || !MediaTypes.isJsonMediaType(contentType) || p.isFile) {
            return false;
        }
        var byteArray = "byte[]".equals(p.dataType) || "ByteArray".equals(p.dataType) || "byte[]".equals(p.baseType) || "ByteArray".equals(p.baseType)
            || p.dataType != null && (p.dataType.contains("byte[]") || p.dataType.contains("ByteArray"));
        return !byteArray;
    }

    /**
     * A field of a url-encoded form without {@code encoding.contentType} is serialized with the {@code form} style,
     * so an object is not a JSON value but a field per property (`explode: true` is the default of the style).
     *
     * @return the model whose properties are the fields, or {@code null} when the field is not an object serialized with a style
     * @throws IllegalArgumentException when the style does not define a serialization of the field
     */
    @Nullable
    static CodegenModel explodedFormObject(CodegenOperation operation, CodegenParameter p, Map<String, ModelsMap> models) {
        if (!isStructuredFormPart(p) || p.contentType != null && !p.contentType.isBlank() || MediaTypes.isContentJson(p)) {
            return null;
        }
        if (p.isArray) {
            throw new IllegalArgumentException(unsupportedFormObjectError(operation, p, "an array of objects has no `form` style serialization"));
        }
        var model = p.isModel ? formObjectModel(p, models) : null;
        if (model == null) {
            throw new IllegalArgumentException(unsupportedFormObjectError(operation, p, "a map or a free-form object has no fixed set of fields"));
        }
        if (Boolean.FALSE.equals(p.vendorExtensions.get(FORM_EXPLODE_EXTENSION)) || p.style != null && !p.style.equals("form")) {
            throw new IllegalArgumentException(unsupportedFormObjectError(operation, p, "only the `form` style with `explode: true` is supported for an object"));
        }
        if (model.getComposedSchemas() != null || model.discriminator != null) {
            throw new IllegalArgumentException(unsupportedFormObjectError(operation, p, "a composed (`oneOf`, `anyOf`, `allOf`) or a polymorphic object has no fixed set of fields"));
        }
        for (var property : model.allVars) {
            var value = property.isArray ? property.items : property;
            if (value == null || value.isArray || value.isModel || value.isMap || value.isFreeFormObject || value.isAnyType) {
                throw new IllegalArgumentException(unsupportedFormObjectError(operation, p, "property `%s` is not a scalar or an array of scalars".formatted(property.baseName)));
            }
        }
        for (var other : operation.formParams) {
            if (other == p) {
                continue;
            }
            var otherModel = isStructuredFormPart(other) && other.isModel && !other.isArray && (other.contentType == null || other.contentType.isBlank())
                ? formObjectModel(other, models)
                : null;
            for (var property : model.allVars) {
                var collides = otherModel == null
                    ? other.baseName.equals(property.baseName)
                    : otherModel.allVars.stream().anyMatch(otherProperty -> otherProperty.baseName.equals(property.baseName));
                if (collides) {
                    throw new IllegalArgumentException(unsupportedFormObjectError(operation, p, "property `%s` has the same field name as field `%s`".formatted(property.baseName, other.baseName)));
                }
            }
        }
        return model;
    }

    @Nullable
    private static CodegenModel formObjectModel(CodegenParameter p, Map<String, ModelsMap> models) {
        for (var modelsMap : models.values()) {
            for (var modelMap : modelsMap.getModels()) {
                if (modelMap.getModel().classname.equals(p.dataType)) {
                    return modelMap.getModel();
                }
            }
        }
        return null;
    }

    private static String unsupportedFormObjectError(CodegenOperation operation, CodegenParameter p, String reason) {
        return """
            Unsupported OpenAPI form field `%s` in operation `%s`: %s.

            A field of an `application/x-www-form-urlencoded` body without `encoding.contentType` is serialized with the `form` style:
            an object is sent as a separate field per property, which is defined for an object with scalar and array of scalars properties only.

            Fix: declare `contentType: application/json` in the `encoding` of the field to send it as JSON, or describe the field as an object with scalar properties.
            The generator option `%s: true` sends every such object as JSON.
            """.formatted(p.baseName, operation.operationId, reason, CodegenParams.URL_ENCODED_FORM_OBJECTS_AS_JSON);
    }
}
