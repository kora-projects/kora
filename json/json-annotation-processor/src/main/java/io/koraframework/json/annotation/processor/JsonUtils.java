package io.koraframework.json.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.NameUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;

import javax.lang.model.element.*;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.List;


public final class JsonUtils {

    private JsonUtils() {}

    private static final List<String> RESTRICTED_PACKAGES = List.of("java.", "javax.", "sun.", "com.sun.", "jdk.", "kotlin.");

    public static boolean isNativePackage(Elements elements, TypeElement element) {
        PackageElement packageOf = elements.getPackageOf(element);
        return RESTRICTED_PACKAGES.stream().anyMatch(s -> packageOf.getQualifiedName().toString().startsWith(s));
    }

    public static String jsonClassPackage(Elements elements, Element typeElement) {
        return elements.getPackageOf(typeElement).getQualifiedName().toString();
    }

    public static String jsonWriterName(Element typeElement) {
        return NameUtils.generatedType(typeElement, "JsonWriter");
    }

    public static String jsonWriterName(Types types, TypeMirror typeMirror) {
        var typeElement = types.asElement(typeMirror);

        return jsonWriterName(typeElement);
    }

    public static String jsonReaderName(TypeElement typeElement) {
        return NameUtils.generatedType(typeElement, "JsonReader");
    }

    public static String jsonReaderName(Types types, TypeMirror typeMirror) {
        var typeElement = types.asElement(typeMirror);

        return jsonReaderName((TypeElement) typeElement);
    }

    @Nullable
    public static VariableElement fieldByParameter(TypeElement jsonClass, VariableElement param) {
        for (var e : jsonClass.getEnclosedElements()) {
            if (e.getKind() != ElementKind.FIELD) {
                continue;
            }
            if (!e.getSimpleName().toString().equals(param.getSimpleName().toString())) {
                continue;
            }
            var element = (VariableElement) e;
            if (element.asType().toString().equals(param.asType().toString())) {
                return element;
            } else {
                return null;
            }
        }
        return null;
    }


    @Nullable
    public static String discriminatorField(Types types, TypeElement element) {
        var discriminator = discriminator(types, element);
        return discriminator == null
            ? null
            : discriminator.field();
    }

    @Nullable
    public static Discriminator discriminator(Types types, TypeElement element) {
        if (element.getModifiers().contains(Modifier.SEALED)) {
            var annotation = AnnotationUtils.findAnnotation(element, JsonTypes.jsonDiscriminatorField);
            if (annotation != null) {
                return new Discriminator(
                    AnnotationUtils.parseAnnotationValueWithoutDefault(annotation, "value"),
                    AnnotationUtils.parseAnnotationValueWithoutDefault(annotation, "defaultValue")
                );
            }
        }
        var superClass = types.asElement(element.getSuperclass());
        if (superClass instanceof TypeElement && superClass.getModifiers().contains(Modifier.SEALED)) {
            var annotation = AnnotationUtils.findAnnotation(superClass, JsonTypes.jsonDiscriminatorField);
            if (annotation != null) {
                return new Discriminator(
                    AnnotationUtils.parseAnnotationValueWithoutDefault(annotation, "value"),
                    AnnotationUtils.parseAnnotationValueWithoutDefault(annotation, "defaultValue")
                );
            }
        }
        for (var directSupertype : types.directSupertypes(element.asType())) {
            if (directSupertype.toString().equals("java.lang.Object")) {
                continue;
            }
            var superelement = types.asElement(directSupertype);
            var discriminator = discriminator(types, (TypeElement) superelement);
            if (discriminator != null) {
                return discriminator;
            }
        }
        return null;
    }

    public static List<String> discriminatorValue(TypeElement element) {
        var annotation = AnnotationUtils.findAnnotation(element, JsonTypes.jsonDiscriminatorValue);
        if (annotation != null) {
            var value = AnnotationUtils.<List<String>>parseAnnotationValueWithoutDefault(annotation, "value");
            if (value != null) {
                if (value.isEmpty()) {
                    throw new ProcessingErrorException("""
                        Json discriminator value can't be empty:
                          %s

                        Problem:
                          @JsonDiscriminatorValue declares an empty value array.

                        Hint:
                          A sealed JSON subtype must have at least one discriminator value so incoming JSON can be matched to that subtype.

                        Fix:
                          Add at least one discriminator value, or remove @JsonDiscriminatorValue to use the subtype simple name by default.
                        """.formatted(element), element, annotation);
                }
                return value;
            }
        }
        return List.of(element.getSimpleName().toString());
    }

    public static void requireConcreteClass(TypeElement jsonClass, String mapperKind, String noMapperReason, String abstractProblem) {
        if (jsonClass.getKind() != ElementKind.CLASS && jsonClass.getKind() != ElementKind.RECORD) {
            throw new ProcessingErrorException("""
                Json%1$s can't be generated for type:
                  %2$s

                Problem:
                  @Json%1$s can be generated only for concrete classes and records.

                Hint:
                  Interfaces, annotations, enums, primitives, and arrays %3$s

                Fix:
                  Move @Json%1$s/@Json to a concrete class or record, or provide a custom Json%1$s<%2$s> component.
                """.formatted(mapperKind, jsonClass, noMapperReason), jsonClass);
        }
        if (jsonClass.getModifiers().contains(Modifier.ABSTRACT)) {
            throw new ProcessingErrorException("""
                Json%1$s can't be generated for abstract type:
                  %2$s

                Problem:
                  %3$s

                Hint:
                  Kora can generate %4$ss for concrete classes and records. Polymorphic sealed hierarchies must use the supported sealed JSON configuration.

                Fix:
                  Make the type concrete, use a supported sealed hierarchy, or provide a custom Json%1$s<%2$s> component.
                """.formatted(mapperKind, jsonClass, abstractProblem, CommonUtils.decapitalize(mapperKind)), jsonClass);
        }
    }

    public static void addMappedField(TypeSpec.Builder typeBuilder,
                                      MethodSpec.Builder constructor,
                                      Types types,
                                      CommonUtils.MappingData mapping,
                                      String fieldName,
                                      ClassName mapperInterface,
                                      TypeName valueType) {
        var mapperClass = mapping.mapperClass();
        var fieldType = mapperClass != null ? TypeName.get(mapperClass) : ParameterizedTypeName.get(mapperInterface, valueType);
        var field = FieldSpec.builder(fieldType, fieldName, Modifier.PRIVATE, Modifier.FINAL);
        if (mapperClass != null && CommonUtils.hasDefaultConstructorAndFinal(types, mapperClass)) {
            field.addModifiers(Modifier.STATIC);
            field.initializer("new $T()", fieldType);
            typeBuilder.addField(field.build());
            return;
        }
        var fieldTag = mapping.toTagAnnotation();
        if (fieldTag != null) {
            field.addAnnotation(fieldTag);
        }
        addConstructorField(typeBuilder, constructor, field.build());
    }

    public static void addConstructorField(TypeSpec.Builder typeBuilder, MethodSpec.Builder constructor, FieldSpec field) {
        typeBuilder.addField(field);
        constructor.addParameter(field.type(), field.name());
        constructor.addStatement("this.$L = $L", field.name(), field.name());
    }

    public record Discriminator(String field, @Nullable String defaultValue) {}
}
