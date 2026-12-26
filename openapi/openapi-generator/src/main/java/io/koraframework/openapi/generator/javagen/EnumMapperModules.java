package io.koraframework.openapi.generator.javagen;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import io.koraframework.openapi.generator.common.Classes;
import org.apache.commons.lang3.StringUtils;

import javax.lang.model.element.Modifier;
import java.util.List;

final class EnumMapperModules {

    record EnumMapping(ClassName className, TypeName valueType) {}

    private final String modelPackage;
    private final boolean isClient;
    private final AnnotationSpec generated;

    EnumMapperModules(String modelPackage, boolean isClient, AnnotationSpec generated) {
        this.modelPackage = modelPackage;
        this.isClient = isClient;
        this.generated = generated;
    }

    JavaFile build(String moduleName, List<EnumMapping> enums) {
        var module = TypeSpec.interfaceBuilder(moduleName)
            .addAnnotation(generated)
            .addAnnotation(Classes.module)
            .addModifiers(Modifier.PUBLIC);
        for (var enumMapping : enums) {
            addFactories(module, enumMapping.className(), enumMapping.valueType());
        }
        return JavaFile.builder(modelPackage, module.build()).build();
    }

    private void addFactories(TypeSpec.Builder module, ClassName enumClassName, TypeName enumValueType) {
        var enumSimpleName = enumClassName.simpleName();

        var jsonWriter = MethodSpec.methodBuilder(StringUtils.uncapitalize(enumSimpleName) + "JsonWriter")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .addAnnotation(Classes.defaultComponent)
            .returns(ParameterizedTypeName.get(Classes.jsonWriter, enumClassName));
        if (isInlineEnumJsonValueType(enumValueType)) {
            jsonWriter.addStatement("return new $T<>($T.values(), $T::getValue, $L)", Classes.enumJsonWriter, enumClassName, enumClassName, enumJsonWriter(enumValueType));
        } else {
            jsonWriter
                .addParameter(ParameterizedTypeName.get(Classes.jsonWriter, enumValueType), "delegate")
                .addStatement("return new $T<>($T.values(), $T::getValue, delegate)", Classes.enumJsonWriter, enumClassName, enumClassName);
        }
        module.addMethod(jsonWriter.build());

        var jsonReader = MethodSpec.methodBuilder(StringUtils.uncapitalize(enumSimpleName) + "JsonReader")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .addAnnotation(Classes.defaultComponent)
            .returns(ParameterizedTypeName.get(Classes.jsonReader, enumClassName));
        if (isInlineEnumJsonValueType(enumValueType)) {
            jsonReader.addStatement("return new $T<>($T.values(), $T::getValue, $L)", Classes.enumJsonReader, enumClassName, enumClassName, enumJsonReader(enumValueType));
        } else {
            jsonReader
                .addParameter(ParameterizedTypeName.get(Classes.jsonReader, enumValueType), "delegate")
                .addStatement("return new $T<>($T.values(), $T::getValue, delegate)", Classes.enumJsonReader, enumClassName, enumClassName);
        }
        module.addMethod(jsonReader.build());

        if (isClient) {
            module.addMethod(MethodSpec.methodBuilder(StringUtils.uncapitalize(enumSimpleName) + "StringParameterConverter")
                .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                .addAnnotation(Classes.defaultComponent)
                .returns(ParameterizedTypeName.get(Classes.stringParameterConverter, enumClassName))
                .addStatement("return new $T<>($T.values(), v -> String.valueOf(v.getValue()))", Classes.enumStringParameterConverter, enumClassName)
                .build());
        } else {
            module.addMethod(MethodSpec.methodBuilder(StringUtils.uncapitalize(enumSimpleName) + "StringParameterReader")
                .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                .addAnnotation(Classes.defaultComponent)
                .returns(ParameterizedTypeName.get(Classes.stringParameterReader, enumClassName))
                .addStatement("return new $T<>($T.values(), v -> String.valueOf(v.getValue()))", Classes.enumStringParameterReader, enumClassName)
                .build());
        }

    }

    private static boolean isInlineEnumJsonValueType(TypeName enumValueType) {
        return enumValueType.equals(ClassName.get(String.class))
               || enumValueType.equals(TypeName.INT.box())
               || enumValueType.equals(TypeName.LONG.box());
    }

    private static CodeBlock enumJsonWriter(TypeName enumValueType) {
        if (enumValueType.equals(ClassName.get(String.class))) {
            return CodeBlock.of("(gen, object) -> {\n"
                                + "  if (object == null) {\n"
                                + "    gen.writeNull();\n"
                                + "  } else {\n"
                                + "    gen.writeString(object);\n"
                                + "  }\n"
                                + "}");
        }
        if (enumValueType.equals(TypeName.INT.box()) || enumValueType.equals(TypeName.LONG.box())) {
            return CodeBlock.of("(gen, object) -> {\n"
                                + "  if (object == null) {\n"
                                + "    gen.writeNull();\n"
                                + "  } else {\n"
                                + "    gen.writeNumber(object);\n"
                                + "  }\n"
                                + "}");
        }
        throw new IllegalStateException(unsupportedEnumJsonValueTypeError(enumValueType));
    }

    private static CodeBlock enumJsonReader(TypeName enumValueType) {
        var streamReadException = ClassName.get("tools.jackson.core.exc", "StreamReadException");
        if (enumValueType.equals(ClassName.get(String.class))) {
            return CodeBlock.of("parser -> switch (parser.currentToken()) {\n"
                                + "  case VALUE_NULL -> null;\n"
                                + "  case VALUE_STRING -> parser.getString();\n"
                                + "  default -> throw new $T(parser, $S + parser.currentToken());\n"
                                + "}", streamReadException, "Expecting VALUE_STRING token, got ");
        }
        if (enumValueType.equals(TypeName.INT.box())) {
            return CodeBlock.of("parser -> switch (parser.currentToken()) {\n"
                                + "  case VALUE_NULL -> null;\n"
                                + "  case VALUE_NUMBER_INT -> parser.getIntValue();\n"
                                + "  default -> throw new $T(parser, $S + parser.currentToken());\n"
                                + "}", streamReadException, "Expecting VALUE_NUMBER_INT token, got ");
        }
        if (enumValueType.equals(TypeName.LONG.box())) {
            return CodeBlock.of("parser -> switch (parser.currentToken()) {\n"
                                + "  case VALUE_NULL -> null;\n"
                                + "  case VALUE_NUMBER_INT -> parser.getLongValue();\n"
                                + "  default -> throw new $T(parser, $S + parser.currentToken());\n"
                                + "}", streamReadException, "Expecting VALUE_NUMBER_INT token, got ");
        }
        throw new IllegalStateException(unsupportedEnumJsonValueTypeError(enumValueType));
    }

    private static String unsupportedEnumJsonValueTypeError(TypeName enumValueType) {
        return """
            Unsupported OpenAPI enum JSON value type: `%s`.

            Inline enum JSON reader/writer generation supports `String`, `Integer`, and `Long`.

            Fix: use a string/integer enum schema, or provide custom JSON mapper for this enum value type.
            """.formatted(enumValueType);
    }
}
