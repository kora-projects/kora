package io.koraframework.openapi.generator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.parser.util.SchemaTypeUtil;
import org.openapitools.codegen.DefaultCodegen;
import org.openapitools.codegen.utils.ModelUtils;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

import static org.openapitools.codegen.utils.ModelUtils.getSchemaItems;

@SuppressWarnings({"rawtypes", "unchecked"})
final class DefaultValues {

    private final DefaultCodegen codegen;
    private final OpenAPI openAPI;
    private final boolean isKotlin;

    DefaultValues(DefaultCodegen codegen, OpenAPI openAPI, boolean isKotlin) {
        this.codegen = codegen;
        this.openAPI = openAPI;
        this.isKotlin = isKotlin;
    }

    String render(Schema originalSchema) {
        Schema schema = ModelUtils.getReferencedSchema(openAPI, originalSchema);
        return render(originalSchema, schema, schema.getDefault());
    }

    private String render(Schema originalSchema, Schema schema, Object defaultValue) {
        if (ModelUtils.isArraySchema(schema)) {
            Object def = defaultValue;
            if (!(def instanceof ArrayNode an)) {
                return null;
            }

            final String pattern;
            if (ModelUtils.isSet(schema)) {
                pattern = isKotlin
                    ? "setOf("
                    : "java.util.Set.of(";
            } else {
                pattern = isKotlin
                    ? "listOf("
                    : "java.util.List.of(";
            }

            Schema<?> itemOriginal = getSchemaItems(schema);
            Schema itemSchema = ModelUtils.getReferencedSchema(openAPI, itemOriginal);
            var builder = new StringBuilder(String.format(Locale.ROOT, pattern));

            int items = 0;
            int i = 1;
            for (JsonNode node : an) {
                String itemValue = render(itemOriginal, itemSchema, node.asText());
                if (itemValue != null) {
                    builder.append(itemValue);
                    items++;
                    if (i != an.size()) {
                        builder.append(", ");
                        i++;
                    }
                }
            }

            if (items == 0) {
                return null;
            }

            return builder.append(")").toString();
        } else if (ModelUtils.isMapSchema(schema) && !(schema instanceof ComposedSchema)) {
            if (defaultValue == null) {
                return null;
            }

            if (schema.getProperties() != null && schema.getProperties().size() > 0) {
                // object is complex object with free-form additional properties
                if (defaultValue != null) {
                    return String.valueOf(schema.getDefault());
                }
                return null;
            }

            String mapInstantiationType = codegen.instantiationTypes().getOrDefault("map", "HashMap");
            final String pattern = "new " + mapInstantiationType + "<%s>()";

            Schema schemaProperties = ModelUtils.getAdditionalProperties(schema);
            if (schemaProperties == null) {
                return null;
            }

            String typeDeclaration = String.format(Locale.ROOT, "String, %s", codegen.getTypeDeclaration(schemaProperties));
            Object java8obj = codegen.additionalProperties().get("java8");
            if (java8obj != null) {
                Boolean java8 = Boolean.valueOf(java8obj.toString());
                if (java8 != null && java8) {
                    typeDeclaration = "";
                }
            }

            return String.format(Locale.ROOT, pattern, typeDeclaration);
        } else if (defaultValue != null && schema.getEnum() != null && originalSchema != schema && originalSchema.get$ref() != null
                   && (ModelUtils.isIntegerSchema(schema) || ModelUtils.isNumberSchema(schema))) {
            // a $ref to an integer/number enum model, its default is the enum constant
            return codegen.toModelName(ModelUtils.getSimpleRef(originalSchema.get$ref())) + "." + codegen.toEnumVarName(String.valueOf(defaultValue), codegen.getTypeDeclaration(schema));
        } else if (ModelUtils.isIntegerSchema(schema)) {
            if (defaultValue != null) {
                if (SchemaTypeUtil.INTEGER64_FORMAT.equals(schema.getFormat())) {
                    return defaultValue + "L";
                } else {
                    return defaultValue.toString();
                }
            }
            return null;
        } else if (ModelUtils.isNumberSchema(schema)) {
            if (defaultValue != null) {
                if (SchemaTypeUtil.FLOAT_FORMAT.equals(schema.getFormat())) {
                    return defaultValue + "f";
                } else if (SchemaTypeUtil.DOUBLE_FORMAT.equals(schema.getFormat())) {
                    if (!isKotlin) {
                        return defaultValue + "d";
                    }
                    // kotlin has no 'd' suffix and doesn't widen an integer literal to Double
                    var value = defaultValue.toString();
                    return value.matches(".*[.eE].*") ? value : value + ".0";
                } else {
                    return isKotlin
                        ? "BigDecimal(\"" + defaultValue + "\")"
                        : "new BigDecimal(\"" + defaultValue + "\")";
                }
            }
            return null;
        } else if (ModelUtils.isBooleanSchema(schema)) {
            if (defaultValue != null) {
                return defaultValue.toString();
            }
            return null;
        } else if (ModelUtils.isURISchema(schema)) {
            if (defaultValue != null) {
                String uriValue = codegen.escapeText(String.valueOf(defaultValue));
                return "java.net.URI.create(\"" + uriValue + "\")";
            }
            return null;
        } else if (ModelUtils.isStringSchema(schema)) {
            if (defaultValue != null) {
                String _default;
                if (defaultValue instanceof Date date) {
                    var dateDef = LocalDate.ofInstant(date.toInstant(), ZoneId.systemDefault()).format(DateTimeFormatter.ISO_DATE);
                    return "java.time.LocalDate.parse(\"" + dateDef + "\", java.time.format.DateTimeFormatter.ISO_DATE)";
                } else if (ModelUtils.isDateSchema(schema) && defaultValue instanceof String ds) {
                    return "java.time.LocalDate.parse(\"" + ds + "\", java.time.format.DateTimeFormatter.ISO_DATE)";
                } else if (ModelUtils.isDateSchema(schema) && defaultValue instanceof Number dn) {
                    return "java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(" + dn.longValue() + "L), java.time.ZoneId.systemDefault())";
                } else if (defaultValue instanceof OffsetDateTime || ModelUtils.isDateTimeSchema(schema)) {
                    final String def;
                    if (defaultValue instanceof OffsetDateTime offsetDateTime) {
                        String dateTimeValue = String.format(Locale.ROOT, offsetDateTime.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), "");
                        def = "java.time.OffsetDateTime.parse(\"" + dateTimeValue + "\", java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)";
                    } else if (defaultValue instanceof String ds) {
                        def = "java.time.OffsetDateTime.parse(\"" + ds + "\", java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)";
                    } else if (defaultValue instanceof Number dn) {
                        def = "java.time.OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(" + dn.longValue() + "L), java.time.ZoneId.systemDefault())";
                    } else {
                        return null;
                    }

                    var dateTimeFormat = codegen.typeMapping().getOrDefault("date-time", codegen.typeMapping().get("DateTime"));
                    if (OffsetDateTime.class.getCanonicalName().equals(dateTimeFormat) || OffsetDateTime.class.getSimpleName().equals(dateTimeFormat)) {
                        return def;
                    } else if (Instant.class.getCanonicalName().equals(dateTimeFormat) || Instant.class.getSimpleName().equals(dateTimeFormat)) {
                        return def + ".toInstant()";
                    } else if (ZonedDateTime.class.getCanonicalName().equals(dateTimeFormat) || ZonedDateTime.class.getSimpleName().equals(dateTimeFormat)) {
                        return def + ".toZonedDateTime()";
                    } else if (LocalDateTime.class.getCanonicalName().equals(dateTimeFormat) || LocalDateTime.class.getSimpleName().equals(dateTimeFormat)) {
                        return def + ".toLocalDateTime()";
                    } else {
                        return null;
                    }
                } else if (defaultValue instanceof UUID || ModelUtils.isUUIDSchema(schema)) {
                    return "java.util.UUID.fromString(" + stringLiteral(String.valueOf(defaultValue)) + ")";
                } else if (defaultValue instanceof byte[] vb) {
                    _default = new String(vb);
                } else {
                    _default = String.valueOf(defaultValue);
                }

                if (schema.getEnum() == null) {
                    return stringLiteral(_default);
                } else {
                    // don't have schema model
                    if (originalSchema == schema) {
                        return stringLiteral(_default);
                    }

                    // convert to enum var name later in postProcessModels
                    return codegen.toModelName(ModelUtils.getSimpleRef(originalSchema.get$ref())) + "." + codegen.toEnumVarName(_default, schema.getType());
                }
            }
            return null;
        } else if (ModelUtils.isObjectSchema(schema)) {
            if (defaultValue != null) {
                return String.valueOf(schema.getDefault());
            }
            return null;
        } else if (ModelUtils.isComposedSchema(schema)) {
            if (defaultValue != null) {
                return String.valueOf(schema.getDefault());
            }
            return null;
        }

        return String.valueOf(schema.getDefault());
    }

    private String stringLiteral(String value) {
        var escaped = codegen.escapeText(value);
        if (isKotlin) {
            escaped = escaped.replace("$", "\\$");
        }
        return "\"" + escaped + "\"";
    }
}
