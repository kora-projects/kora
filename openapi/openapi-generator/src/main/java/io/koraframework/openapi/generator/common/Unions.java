package io.koraframework.openapi.generator.common;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.CodegenProperty;
import org.openapitools.codegen.model.ModelsMap;
import org.openapitools.codegen.utils.ModelUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@NullMarked
public final class Unions {

    private static final Logger logger = LoggerFactory.getLogger(Unions.class);

    /**
     * Marks an anyOf without a discriminator that has a member which is not an object schema: it is a sealed interface, as a oneOf without a discriminator is.
     */
    public static final String ANY_OF_UNION_EXTENSION = "x-kora-any-of-union";
    /**
     * Declarations of a property that members of an anyOf of object schemas declare with different types, one per type.
     */
    public static final String ANY_OF_TYPES_EXTENSION = "x-kora-any-of-types";

    /**
     * A member of a oneOf or an anyOf without a discriminator.
     *
     * @param model    class of an object schema that implements the sealed interface itself, {@code null} for any other member
     * @param property the member as it is declared: a string, a number, an array, a map or an enum is wrapped into a subtype with a single value
     */
    public record OneOfMember(@Nullable CodegenModel model, CodegenProperty property) {}

    /**
     * The kind of a JSON value a type is read from: a subtype of a union without a discriminator is chosen by it.
     */
    public enum JsonValueKind {
        STRING("a JSON string", "VALUE_STRING"),
        INTEGER("a JSON integer", "VALUE_NUMBER_INT"),
        FLOAT("a JSON number", "VALUE_NUMBER_FLOAT"),
        BOOLEAN("a JSON boolean", "VALUE_TRUE", "VALUE_FALSE"),
        ARRAY("a JSON array", "START_ARRAY"),
        OBJECT("a JSON object", "START_OBJECT");

        private final String description;
        private final List<String> tokens;

        JsonValueKind(String description, String... tokens) {
            this.description = description;
            this.tokens = List.of(tokens);
        }

        public String description() {
            return description;
        }
    }

    private final Map<String, ModelsMap> models;
    private final String modelPackage;

    public Unions(Map<String, ModelsMap> models, String modelPackage) {
        this.models = models;
        this.modelPackage = modelPackage;
    }

    /**
     * @return true when the oneOf member references the schema of the model, so the model implements the oneOf interface
     */
    public boolean isOneOfMember(CodegenProperty member, CodegenModel model) {
        if (member.getRef() == null) {
            return false;
        }
        var memberModels = models.get(ModelUtils.getSimpleRef(member.getRef()));
        return memberModels != null && memberModels.getModels().getFirst().getModel().classname.equals(model.classname);
    }

    /**
     * A oneOf without a discriminator, or an anyOf without a discriminator that has a member which is not an object schema.
     * An anyOf of object schemas only is a single class with the properties of every member.
     */
    public static boolean isUnionWithoutDiscriminator(CodegenModel model) {
        return model.discriminator == null && (!model.oneOf.isEmpty() || Boolean.TRUE.equals(model.vendorExtensions.get(ANY_OF_UNION_EXTENSION)));
    }

    /**
     * @return members of a schema generated as a sealed interface its object members implement, {@code null} when the schema is not one
     */
    @Nullable
    public static List<CodegenProperty> unionMemberSchemas(CodegenModel model) {
        var composed = model.getComposedSchemas();
        if (composed == null) {
            return null;
        }
        if (composed.getOneOf() != null) {
            return composed.getOneOf();
        }
        return Boolean.TRUE.equals(model.vendorExtensions.get(ANY_OF_UNION_EXTENSION)) ? composed.getAnyOf() : null;
    }

    public static String unionKeyword(CodegenModel model) {
        return model.oneOf.isEmpty() ? "anyOf" : "oneOf";
    }

    /**
     * Members of a oneOf or an anyOf without a discriminator. Such a schema is a sealed interface: an object schema implements it,
     * any other member gets a wrapper subtype. JSON is written by the actual subtype and read by the kind of the JSON value,
     * see {@link #unionReaderAmbiguity}.
     */
    public List<OneOfMember> oneOfWithoutDiscriminatorMembers(CodegenModel model) {
        var result = new ArrayList<OneOfMember>();
        var members = unionMemberSchemas(model);
        for (var member : members == null ? List.<CodegenProperty>of() : members) {
            var memberModels = member.getRef() == null ? null : models.get(ModelUtils.getSimpleRef(member.getRef()));
            var memberModel = memberModels == null ? null : memberModels.getModels().getFirst().getModel();
            if (memberModel == null || memberModel.isEnum || memberModel.isMap || memberModel.isArray || memberModel.isPrimitiveType) {
                result.add(new OneOfMember(null, member));
            } else if (result.stream().noneMatch(m -> m.model() == memberModel)) {
                result.add(new OneOfMember(memberModel, member));
            }
        }
        return result;
    }

    /**
     * @return the kind of a JSON value the type is read from, {@code null} when it is not known: an any type, a sealed interface of another union
     */
    @Nullable
    public JsonValueKind jsonValueKind(TypeName valueType) {
        var type = valueType.withoutAnnotations();
        if (type instanceof ArrayTypeName) {
            // byte[] is a base64 string
            return JsonValueKind.STRING;
        }
        if (type instanceof ParameterizedTypeName parameterized) {
            var raw = parameterized.rawType().canonicalName();
            if (raw.equals("java.util.Map")) {
                return JsonValueKind.OBJECT;
            }
            return raw.equals("java.util.List") || raw.equals("java.util.Set") || raw.equals("java.util.Collection") ? JsonValueKind.ARRAY : null;
        }
        if (!(type.box() instanceof ClassName className)) {
            return null;
        }
        switch (className.canonicalName()) {
            case "java.lang.String", "java.util.UUID", "java.net.URI" -> {
                return JsonValueKind.STRING;
            }
            case "java.lang.Integer", "java.lang.Long", "java.lang.Short", "java.math.BigInteger" -> {
                return JsonValueKind.INTEGER;
            }
            case "java.lang.Float", "java.lang.Double", "java.math.BigDecimal" -> {
                return JsonValueKind.FLOAT;
            }
            case "java.lang.Boolean" -> {
                return JsonValueKind.BOOLEAN;
            }
            default -> {
            }
        }
        if (className.packageName().equals("java.time")) {
            return JsonValueKind.STRING;
        }
        if (!className.packageName().equals(modelPackage)) {
            return null;
        }
        for (var modelsMap : models.values()) {
            var model = modelsMap.getModels().getFirst().getModel();
            if (!model.classname.equals(className.simpleName())) {
                continue;
            }
            if (!model.isEnum) {
                return isUnionWithoutDiscriminator(model) ? null : JsonValueKind.OBJECT;
            }
            if (model.isString) {
                return JsonValueKind.STRING;
            }
            if (model.isInteger || model.isLong || "Integer".equals(model.dataType) || "Long".equals(model.dataType)) {
                return JsonValueKind.INTEGER;
            }
            return "Float".equals(model.dataType) || "Double".equals(model.dataType) || "BigDecimal".equals(model.dataType) ? JsonValueKind.FLOAT : null;
        }
        return null;
    }

    /**
     * A subtype of a union without a discriminator is read by the kind of the JSON value, so every subtype has to be read from a kind of its own.
     *
     * @param subtypes subtype name to the type its value is read as, in the order of declaration
     * @return why a reader can't be generated, {@code null} when it can
     */
    @Nullable
    public String unionReaderAmbiguity(Map<String, TypeName> subtypes) {
        var byKind = new HashMap<JsonValueKind, String>();
        for (var subtype : subtypes.entrySet()) {
            var kind = jsonValueKind(subtype.getValue());
            if (kind == null) {
                return "it is not known what JSON value subtype `%s` is read from".formatted(subtype.getKey());
            }
            var other = byKind.putIfAbsent(kind, subtype.getKey());
            if (other != null) {
                return "subtypes `%s` and `%s` are both read from %s, so nothing tells which one to read".formatted(other, subtype.getKey(), kind.description());
            }
        }
        return null;
    }

    /**
     * @param hasInteger whether another subtype of the union is read from a JSON integer: when none is, an integer is a value of the float subtype too
     * @return names of the JSON tokens a subtype of the kind is read from
     */
    public static List<String> jsonTokens(JsonValueKind kind, boolean hasInteger) {
        if (kind == JsonValueKind.FLOAT && !hasInteger) {
            return List.of("VALUE_NUMBER_FLOAT", "VALUE_NUMBER_INT");
        }
        return kind.tokens;
    }

    /**
     * @param source         what the union is: a schema or a property of a schema
     * @param subtypeReaders readers an own reader of the union can be built from, see {@link #oneOfSubtypeReader}
     * @param ambiguity      why a reader can't be generated, see {@link #unionReaderAmbiguity}
     */
    public void warnUnionWithoutReader(String source, String keyword, String className, List<String> subtypeReaders, String ambiguity) {
        logger.warn("""
            {} is {} without a discriminator: it is generated as a sealed interface `{}`.
            JSON writer is generated, but JSON reader can't be generated: {}.
            Provide an own `JsonReader<{}>` component where it is read: a server request body, a client response body or a field of a model that is read.
            It can be built from the readers of the subtypes:
            {}""",
            source, "anyOf".equals(keyword) ? "an anyOf" : "a oneOf", className, ambiguity, className,
            subtypeReaders.stream().map(reader -> "  - " + reader).collect(Collectors.joining("\n")));
    }

    /**
     * @param subtype    simple name of a subtype of a oneOf or an anyOf without a discriminator
     * @param valueType  type of the wrapped value, or {@code null} when the subtype is a class of an object schema
     * @return the reader an application already has for the subtype: of the subtype itself or of the value it wraps
     */
    public static String oneOfSubtypeReader(String subtype, @Nullable String valueType) {
        if (valueType == null) {
            return "JsonReader<%s>".formatted(subtype);
        }
        // packages are dropped: java.util.List<java.lang.String> -> List<String>
        return "JsonReader<%s> for the value of %s".formatted(valueType.replaceAll("\\b[a-z_][\\w$]*\\.", ""), subtype);
    }

    /**
     * Name of the wrapper subtype of a oneOf member that is not an object schema, by the type of its value: {@code StringValue}, {@code ListStringValue}
     */
    public static String oneOfValueName(TypeName valueType) {
        return TypeNames.simpleName(valueType) + "Value";
    }
}
