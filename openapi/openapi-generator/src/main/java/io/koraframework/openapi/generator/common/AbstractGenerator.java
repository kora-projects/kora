package io.koraframework.openapi.generator.common;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.openapitools.codegen.*;
import org.openapitools.codegen.model.ModelsMap;
import org.openapitools.codegen.model.OperationsMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.lang.model.SourceVersion;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@NullMarked
public abstract class AbstractGenerator<C, R> {

    private static final Logger logger = LoggerFactory.getLogger(AbstractGenerator.class);

    public CodegenParams params;
    public String apiPackage;
    public String modelPackage;
    public String outputFolder;
    public Map<String, ModelsMap> models;
    public Map<String, String> typeMapping;
    public Map<String, OperationsMap> operationsByClassName;
    public SecurityData security;
    public DefaultCodegen naming;
    public ModelHierarchy hierarchy;
    public Unions unions;

    public abstract R generate(C ctx);

    /**
     * A subtype implements the accessors its sealed parent declares, so a property both declare must have one type.
     *
     * @throws IllegalArgumentException when the subtype declares the property with a type the accessor of the parent cannot have
     */
    protected void checkSealedParentProperty(CodegenModel model, CodegenProperty property) {
        var inherited = hierarchy.sealedParentProperty(model, property);
        if (inherited == null || property.isAnyType || inherited.property().isAnyType) {
            return;
        }
        var parentProperty = inherited.property();
        // an inline enum is a string here, its class is the one of the parent
        var parentType = asType(parentProperty).box().withoutAnnotations();
        var type = asType(property).box().withoutAnnotations();
        // a model of a subtype may extend the model of the parent
        if (!parentType.equals(type) && !(parentProperty.isModel && property.isModel)) {
            throw new IllegalArgumentException(sealedParentPropertyTypeError(model, property, inherited.parent(), parentType.toString(), type.toString()));
        }
        if (property.name.equals(inherited.parent().discriminator.getPropertyName())) {
            // the discriminator is required and not nullable, whatever the schemas declare
            return;
        }
        if (property.isNullable && !parentProperty.isNullable) {
            // a subtype is also a value of its parent schema, which does not allow null
            logger.warn("""
                Invalid OpenAPI schema `{}`: property `{}` is nullable, but the same property of its discriminator parent `{}` is not.

                A value of a subtype must also be valid against the parent schema, so null is never valid and the property is generated as not nullable.

                Fix: remove `nullable: true` from property `{}` in schema `{}`, or add it to the property in schema `{}`.
                """, model.name, property.baseName, inherited.parent().name, property.baseName, model.name, inherited.parent().name);
            property.isNullable = false;
        }
        // a nullable property that is not required is a JsonNullable, any other one is a plain value
        var required = property.required || parentProperty.required;
        var parentJsonNullable = parentProperty.isNullable && !parentProperty.required;
        var jsonNullable = property.isNullable && !required;
        if (parentJsonNullable != jsonNullable) {
            throw new IllegalArgumentException(sealedParentPropertyTypeError(model, property, inherited.parent(),
                propertyPresence(parentProperty.required, parentProperty.isNullable), propertyPresence(required, property.isNullable)));
        }
    }

    private static String propertyPresence(boolean required, boolean nullable) {
        return (required ? "required" : "not required") + ", " + (nullable ? "nullable" : "not nullable");
    }

    private static String sealedParentPropertyTypeError(CodegenModel model, CodegenProperty property, CodegenModel parent, String parentDeclares, String modelDeclares) {
        return """
            Invalid OpenAPI schema `%s`: property `%s` differs from the same property of its discriminator parent `%s`.

            Parent `%s` declares: %s
            Subtype `%s` declares: %s

            A discriminator subtype implements the accessors of its parent, so a property both of them declare must have the same type, `required` and `nullable`.

            Fix: declare property `%s` the same way in both schemas, or remove it from schema `%s` so it is inherited from the parent.
            """.formatted(model.name, property.baseName, parent.name, parent.name, parentDeclares, model.name, modelDeclares, property.baseName, model.name);
    }

    protected static String camelize(String s) {
        return org.openapitools.codegen.utils.StringUtils.camelize(s);
    }

    protected static String capitalize(String s) {
        return StringUtils.capitalize(s);
    }

    /**
     * OpenAPI allows an operation to declare a response for a whole status-code range: {@code 1XX},
     * {@code 2XX}, {@code 3XX}, {@code 4XX} or {@code 5XX} (see the OpenAPI 3 "Responses Object").
     * These are not exact codes, so they cannot be emitted where an {@code int} status is required
     * and cannot be registered directly on a {@code @ResponseCodeMapper(code = ...)}.
     */
    public static boolean isRangeCode(CodegenResponse response) {
        return !response.isDefault && response.code != null && response.code.matches("[1-5]XX");
    }

    /** Inclusive lower bound of a range code, e.g. {@code "4XX"} -> {@code 400}. */
    public static int rangeCodeLowerBound(String code) {
        return (code.charAt(0) - '0') * 100;
    }

    /** Exclusive upper bound of a range code, e.g. {@code "4XX"} -> {@code 500}. */
    public static int rangeCodeUpperBound(String code) {
        return rangeCodeLowerBound(code) + 100;
    }

    /** Whether a range response or an OpenAPI {@code default} response carries a runtime-supplied status code. */
    public static boolean hasDynamicStatusCode(CodegenResponse response) {
        return response.isDefault || isRangeCode(response);
    }

    /** Whether an exact or range code is a {@code 2xx} success; the OpenAPI {@code default} response never is. */
    public static boolean isSuccessCode(CodegenResponse response) {
        if (response.isDefault) {
            return false;
        }
        var code = isRangeCode(response) ? rangeCodeLowerBound(response.code) : Integer.parseInt(response.code);
        return code >= 200 && code < 300;
    }

    /**
     * Security scheme names such as {@code api-key} or {@code partner.token} are not valid identifiers,
     * so generated variables, parameters and methods use their sanitized form.
     */
    protected String securitySchemeVarName(String securitySchemeName) {
        return SourceVersion.isIdentifier(securitySchemeName) && !SourceVersion.isKeyword(securitySchemeName) ? securitySchemeName : naming.toVarName(securitySchemeName);
    }

    public TypeName asType(OperationsMap ctx, CodegenOperation operation, CodegenParameter param) {
        if (param.isBodyParam && isBareObject(param) && params.rawBodyMode != CodegenParams.RawBodyMode.OBJECT) {
            return requestBodyType();
        }
        if (param.getSchema() != null) {
            return asType(param.getSchema());
        }
        if (param.getContent() != null && !param.getContent().isEmpty()) {
            var content = param.getContent().sequencedEntrySet().getFirst();
            var schema = content.getValue().getSchema();
            if (schema != null) {
                return asType(schema);
            }
        }
        var type = asType(param);
        if (type != null) {
            return type;
        }

        if (param.isFormParam && param.isFile) {
            return Classes.formPart;
        }
        if (param.isFormParam) {
            if (param.isModel) {
                return ClassName.get(modelPackage, param.dataType);
            }
            return ClassName.bestGuess(param.dataType);
        }
        if (param.isModel) {
            return ClassName.get(modelPackage, param.dataType);
        }
        if (param.isEnumRef) {
            return ClassName.get(modelPackage, Objects.requireNonNullElse(param.datatypeWithEnum, param.dataType));
        }
        if (param.isEnum) {
            if (param.dataType.contains(".")) {
                return ClassName.bestGuess(param.dataType);
            }
        }
        throw new IllegalArgumentException("""
            Cannot resolve Java type for OpenAPI parameter `%s`.

            Parameter dataType: `%s`
            Parameter baseType: `%s`
            Location flags: path=%s, query=%s, header=%s, cookie=%s, form=%s, body=%s

            Fix: make sure the parameter schema has a supported OpenAPI type/format or references a generated model.
            """.formatted(param.paramName, param.dataType, param.baseType, param.isPathParam, param.isQueryParam, param.isHeaderParam, param.isCookieParam, param.isFormParam, param.isBodyParam));
    }

    private static boolean isScalar(IJsonSchemaValidationProperties schema) {
        return schema.getIsNumber() || schema.getIsInteger() || schema.getIsLong() || schema.getIsShort()
               || schema.getIsFloat() || schema.getIsDouble() || schema.getIsDecimal() || schema.getIsBoolean()
               || schema.getIsString() || schema.getIsUuid() || schema.getIsDate() || schema.getIsDateTime();
    }

    /**
     * A schema without a type at all — `additionalProperties: true` or an empty schema — which the
     * OpenAPI generator reports through the `AnyType` mapping.
     */
    private boolean isAnyType(IJsonSchemaValidationProperties schema) {
        var anyType = typeMapping == null ? null : typeMapping.get("AnyType");
        return Objects.equals(schema.getDataType(), Objects.requireNonNullElse(anyType, "oas_any_type_not_mapped"));
    }

    /**
     * `date-time` follows `typeMappings` and falls back to {@link OffsetDateTime}. The supported set is
     * the same one {@code KoraCodegen} already accepts when it renders default values for such fields.
     */
    private TypeName dateTimeType() {
        var mapped = typeMapping == null ? null : typeMapping.getOrDefault("date-time", typeMapping.get("DateTime"));
        if (mapped == null) {
            return ClassName.get(OffsetDateTime.class);
        }
        if (isMappedTo(mapped, Instant.class)) {
            return ClassName.get(Instant.class);
        }
        if (isMappedTo(mapped, ZonedDateTime.class)) {
            return ClassName.get(ZonedDateTime.class);
        }
        if (isMappedTo(mapped, LocalDateTime.class)) {
            return ClassName.get(LocalDateTime.class);
        }
        return ClassName.get(OffsetDateTime.class);
    }

    private static boolean isMappedTo(String mapped, Class<?> type) {
        return type.getSimpleName().equals(mapped) || type.getCanonicalName().equals(mapped);
    }

    /**
     * Length and pattern constraints are validated for strings only: a uuid, a date, a byte array or an enum
     * has no such validator, so the application graph could not be built.
     */
    protected boolean isValidatedAsString(IJsonSchemaValidationProperties schema) {
        return !schema.getIsEnum() && ClassName.get(String.class).equals(asType(schema));
    }

    /**
     * Warns that length and pattern constraints declared in the contract for a non-string type are not validated.
     *
     * @param owner where the property or parameter is declared, e.g. {@code model `Event`}
     */
    protected void warnIgnoredStringValidation(IJsonSchemaValidationProperties schema, String owner) {
        var constraints = new ArrayList<String>(3);
        if (schema.getMinLength() != null) {
            constraints.add("minLength");
        }
        if (schema.getMaxLength() != null) {
            constraints.add("maxLength");
        }
        if (schema.getPattern() != null) {
            constraints.add("pattern");
        }
        if (!params.enableValidation || constraints.isEmpty() || isValidatedAsString(schema)) {
            return;
        }
        var name = schema instanceof CodegenProperty p ? p.baseName : schema instanceof CodegenParameter p ? p.baseName : "";
        var type = schema.getIsEnum() ? "an enum" : asType(schema).toString();
        var message = "Validation constraints %s of `%s` in %s are ignored: they are validated for strings only, but the type is generated as %s. Remove them from the OpenAPI contract or validate the value in the application code."
            .formatted(String.join("/", constraints), name, owner, type);
        if (params.reportedWarnings.add(message)) {
            logger.warn(message);
        }
    }

    /**
     * Whether the items of an array or the values of a map (at any nesting depth) are models that have to be validated.
     */
    protected static boolean hasModelItems(IJsonSchemaValidationProperties schema) {
        var items = schema.getItems();
        return items != null && (items.getIsModel() || (items.getIsArray() || items.getIsMap()) && hasModelItems(items));
    }

    public TypeName asType(IJsonSchemaValidationProperties schema) {
        var type = schemaType(schema);
        // response bodies become type arguments of the response mappers and ApiResponses, which can not be primitives
        if (schema instanceof CodegenResponse) {
            return type.box();
        }
        return type;
    }

    private TypeName schemaType(IJsonSchemaValidationProperties schema) {
        if (schema instanceof CodegenResponse rs) {
            if (rs.isFile) {
                return ArrayTypeName.of(TypeName.BYTE);
            }
            if (isBareObject(rs) && params.rawBodyMode != CodegenParams.RawBodyMode.OBJECT) {
                if (params.codegenMode.isServer() && params.rawBodyMode == CodegenParams.RawBodyMode.BODY) {
                    return Classes.httpBodyOutput;
                }
                return hasStreamingBody(rs) ? ClassName.get(java.io.InputStream.class) : ArrayTypeName.of(TypeName.BYTE);
            }
            if (isMapResponse(rs) && !isBareObject(rs)) {
                return asType(rs.returnProperty);
            }
        }
        if (schema.getIsModel() && schema instanceof CodegenModel c) {
            return ClassName.get(modelPackage, c.getClassname());
        }
        if (isAnyType(schema)) {
            // a type-less composed schema, e.g. `allOf: [{}, {description: ...}]`
            return ClassName.get(Object.class);
        }
        if (schema.getComposedSchemas() != null && (schema.getComposedSchemas().getAllOf() != null || schema.getComposedSchemas().getOneOf() != null || schema.getComposedSchemas().getAnyOf() != null)) {
            if (schema instanceof CodegenModel c) {
                return ClassName.get(modelPackage, c.getClassname());
            }
            return ClassName.get(modelPackage, schema.getDataType());
        }
        if (schema.getIsArray()) {
            return ParameterizedTypeName.get(ClassName.get(List.class), asType(schema.getItems()).box());
        }
        if (schema.getIsMap()) {
            if (schema.getAdditionalProperties() == null) {
                return ClassName.get(Object.class);
            }
            return ParameterizedTypeName.get(ClassName.get(Map.class), ClassName.get(String.class), asType(schema.getAdditionalProperties()).box());
        }
        if (schema.getIsBinary() || schema.getIsByteArray()) {
            // Kotlin mode does not treat `byte[]` as a primitive, so a `format: byte` body is flagged as a model there
            return ArrayTypeName.of(TypeName.BYTE);
        }
        if (schema.getIsModel()) {
            if (schema.getDataType().contains(".")) {
                return ClassName.bestGuess(schema.getDataType());
            }
            // a top level scalar body is flagged as a model when its data type is not a language primitive
            if (!isScalar(schema)) {
                return ClassName.get(modelPackage, schema.getDataType());
            }
        }
        if (schema.getIsEnum()) {
            if (schema instanceof CodegenProperty p) {
                if (p.isInnerEnum) {
                    // this will be handled on model generator level
                    return ClassName.get(String.class);
                }
            }
            if (schema.getDataType().contains(".")) {
                return ClassName.bestGuess(schema.getDataType());
            }
            if (schema instanceof CodegenProperty p) {
                return ClassName.get(modelPackage, p.datatypeWithEnum);
            }
            if (schema instanceof CodegenParameter p) {
                if (schema.getRef() == null) {
                    // this will be handled on model generator level
                    return ClassName.get(String.class);
                }
                return ClassName.get(modelPackage, p.datatypeWithEnum);
            }
            return ClassName.get(modelPackage, schema.getDataType());
        }
        if (schema instanceof CodegenProperty p && p.isEnumRef) {
            return ClassName.get(modelPackage, schema.getDataType());
        }
        if (schema instanceof CodegenParameter p && p.isEnumRef) {
            return ClassName.get(modelPackage, schema.getDataType());
        }
        if ("Object".equals(schema.getDataType()) || isAnyType(schema) || schema instanceof CodegenProperty p && p.isFreeFormObject) {
            return ClassName.get(Object.class);
        }
        if (schema.getIsLong()) {
            return TypeName.LONG;
        }
        if (schema.getIsInteger()) {
            return TypeName.INT;
        }
        if (schema.getIsDouble()) {
            return TypeName.DOUBLE;
        }
        if (schema.getIsFloat()) {
            return TypeName.FLOAT;
        }
        if (schema.getIsShort()) {
            return TypeName.SHORT;
        }
        if (schema.getIsDecimal() || schema.getIsNumber()) {
            return ClassName.get(BigDecimal.class);
        }
        if (schema.getIsBinary()) {
            return ArrayTypeName.of(TypeName.BYTE);
        }
        if (schema.getIsDate()) {
            return ClassName.get(LocalDate.class);
        }
        if (schema.getIsDateTime()) {
            return dateTimeType();
        }
        if (schema.getIsBoolean()) {
            return TypeName.BOOLEAN;
        }
        if (schema.getIsUuid()) {
            return ClassName.get(UUID.class);
        }

        if (schema.getIsString()) {
            if ("uri".equals(schema.getFormat())) {
                return ClassName.get(URI.class);
            }
            return ClassName.get(String.class);
        }
        if (schema.getRef() != null) {
            // must be model one
            return ClassName.get(modelPackage, schema.getDataType());
        }
        if (schema.getIsModel()) {
            return ClassName.get(modelPackage, schema.getDataType());
        }
        throw new IllegalArgumentException("""
            Cannot resolve Java type for OpenAPI schema.

            Schema dataType: `%s`
            Schema format: `%s`
            Schema ref: `%s`
            Schema flags: model=%s, array=%s, map=%s, enum=%s, string=%s, number=%s, boolean=%s

            Fix: use a supported OpenAPI schema type/format, add a `$ref` to a model schema, or adjust `rawBodyMode` for bare object bodies.
            """.formatted(
            schema.getDataType(),
            schema.getFormat(),
            schema.getRef(),
            schema.getIsModel(),
            schema.getIsArray(),
            schema.getIsMap(),
            schema.getIsEnum(),
            schema.getIsString(),
            schema.getIsNumber(),
            schema.getIsBoolean()
        ));
    }

    protected TypeName requestBodyType() {
        if (params.rawBodyMode == CodegenParams.RawBodyMode.BYTES) {
            return ArrayTypeName.of(TypeName.BYTE);
        }
        if (params.rawBodyMode == CodegenParams.RawBodyMode.OBJECT) {
            return ClassName.get(Object.class);
        }
        return params.codegenMode.isClient()
            ? Classes.httpBodyOutput
            : Classes.httpBodyInput;
    }

    protected static boolean isBareObject(IJsonSchemaValidationProperties schema) {
        if (schema instanceof CodegenResponse response) {
            // a response does not carry additionalProperties, so a map with typed values is told apart by isFreeFormObject
            return "Object".equals(response.dataType) || response.isFreeFormObject;
        }
        return "Object".equals(schema.getDataType())
               || schema.getIsMap() && schema.getAdditionalProperties() == null
               || schema instanceof CodegenProperty p && p.isFreeFormObject
               || schema instanceof CodegenParameter cp && cp.isFreeFormObject;
    }

    /**
     * A map response never carries additionalProperties, and its isMap flag depends on the value type: it is not set
     * for a map of primitive arrays. So the map is told by the container type too, and its value type is the one of returnProperty.
     */
    private static boolean isMapResponse(CodegenResponse response) {
        return (response.isMap || "map".equals(response.containerType)) && response.returnProperty != null;
    }

    protected boolean requiresJsonMapper(IJsonSchemaValidationProperties schema) {
        return !isBareObject(schema) || params.rawBodyMode == CodegenParams.RawBodyMode.OBJECT;
    }

    protected boolean usesOperationObjectMapper(CodegenResponse response) {
        return params.rawBodyMode == CodegenParams.RawBodyMode.OBJECT && isRawResponse(response)
            && asType(response).equals(ClassName.get(Object.class));
    }

    @Nullable
    protected ParameterizedTypeName rawResponseEntityType(CodegenOperation operation) {
        if (operation.responses.stream().noneMatch(AbstractGenerator::hasStreamingBody)) {
            return null;
        }
        return ParameterizedTypeName.get(Classes.httpResponseEntity, ClassName.get(java.io.InputStream.class));
    }

    public static final String STREAMING_BODY = "x-kora-streaming-body";

    protected static boolean hasStreamingBody(CodegenResponse response) {
        return Boolean.TRUE.equals(response.vendorExtensions.get(STREAMING_BODY));
    }

    public static boolean isRawResponse(CodegenResponse response) {
        return response.dataType != null && !response.isFile && isBareObject(response);
    }

    @Nullable
    protected TypeName streamingClientReturnType(CodegenOperation operation, ClassName errorType) {
        var entityType = rawResponseEntityType(operation);
        if (entityType == null || params.clientResponseMode == CodegenParams.ClientResponseMode.SUCCESSFUL) {
            return entityType;
        }
        return ParameterizedTypeName.get(Classes.either, entityType, hasErrorResponses(operation) ? errorType : ClassName.get(Void.class));
    }

    protected boolean usesStreamingOperationMapper(CodegenOperation operation) {
        return rawResponseEntityType(operation) != null
            && (params.clientResponseMode == CodegenParams.ClientResponseMode.SEALED || hasErrorResponses(operation));
    }

    protected static boolean hasErrorResponses(CodegenOperation operation) {
        return operation.responses.stream().anyMatch(response -> !isSuccessCode(response));
    }

    protected boolean usesSuccessfulResponseMapper(OperationsMap ctx, CodegenOperation operation) {
        return params.clientResponseMode == CodegenParams.ClientResponseMode.SUCCESSFUL && (hasErrorResponses(operation)
            || rawResponseEntityType(operation) == null && !clientReturnType(ctx, operation).equals(fullResponseType(ctx, operation)));
    }

    protected ClassName fullResponseType(OperationsMap ctx, CodegenOperation operation) {
        return ClassName.get(apiPackage, ctx.get("classname") + "Responses", capitalize(operation.operationId) + "ApiResponse");
    }

    protected TypeName clientReturnType(OperationsMap ctx, CodegenOperation operation) {
        var responseClassName = fullResponseType(ctx, operation);
        var streamingType = streamingClientReturnType(operation, responseClassName);
        if (streamingType != null) {
            return streamingType;
        }
        if (params.clientResponseMode != CodegenParams.ClientResponseMode.SUCCESSFUL) {
            return responseClassName;
        }
        var successfulResponses = operation.responses.stream()
            .filter(AbstractGenerator::isSuccessCode)
            .toList();
        if (successfulResponses.size() == 1) {
            var response = successfulResponses.getFirst();
            return operation.responses.size() == 1
                ? responseClassName
                : responseClassName.nestedClass(capitalize(operation.operationId) + response.code + "ApiResponse");
        }
        if (successfulResponses.size() > 1) {
            var dataType = successfulResponses.getFirst().dataType;
            if (dataType != null && successfulResponses.stream().allMatch(response -> dataType.equals(response.dataType))) {
                return responseClassName.nestedClass(responseClassName.simpleName().replaceAll("ApiResponse$", "") + sanitizeSharedResponseName(dataType) + "ApiResponse");
            }
        }
        return responseClassName;
    }

    protected static String responseExceptionSimpleName(OperationsMap ctx, CodegenResponse response) {
        return ctx.get("classname") + (response.dataType == null ? "NoContent" : sanitizeSharedResponseName(response.dataType)) + "HttpClientResponseException";
    }

    protected static String sanitizeSharedResponseName(String dataType) {
        var name = dataType.replaceAll("[^a-zA-Z0-9]", "");
        return name.isBlank() ? "Content" : capitalize(name);
    }

    protected static List<CodegenParameter> declaredParameters(CodegenOperation operation) {
        return operation.allParams.stream()
            .filter(p -> !p.isFormParam)
            .filter(p -> !p.isHeaderParam || operation.implicitHeadersParams == null
                || operation.implicitHeadersParams.stream().noneMatch(h -> h.paramName.equals(p.paramName)))
            .toList();
    }

    protected static boolean isByteArrayType(CodegenParameter p) {
        return "byte[]".equals(p.dataType) || "ByteArray".equals(p.dataType);
    }

    protected static boolean isByteArrayArrayType(CodegenParameter p) {
        return p.isArray
            && ("byte[]".equals(p.baseType)
                || "ByteArray".equals(p.baseType)
                || (p.dataType != null && (p.dataType.contains("byte[]") || p.dataType.contains("ByteArray"))));
    }

    @Nullable
    protected CodegenModel explodedFormObject(CodegenOperation operation, CodegenParameter p) {
        // the option keeps an object a JSON value of a single field
        return params.urlEncodedFormObjectsAsJson ? null : FormParts.explodedFormObject(operation, p, models);
    }

    protected boolean hasRawBodyHeaders(CodegenOperation operation) {
        for (var param : operation.allParams) {
            if (param.isBodyParam && (!MediaTypes.isContentJson(param) || isBareObject(param) && params.rawBodyMode != CodegenParams.RawBodyMode.OBJECT)) {
                return true;
            }
        }
        return false;
    }
}
