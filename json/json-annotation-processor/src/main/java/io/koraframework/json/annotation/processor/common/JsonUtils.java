package io.koraframework.json.annotation.processor.common;

import com.palantir.javapoet.ClassName;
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
import java.util.function.Function;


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

    public record Discriminator(String field, @Nullable String defaultValue) {}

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

    public static String jsonName(VariableElement param, @Nullable AnnotationMirror jsonField, CommonUtils.@Nullable NameConverter nameConverter) {
        var name = param.getSimpleName().toString();
        if (jsonField == null) {
            return nameConverter == null ? name : nameConverter.convert(name);
        }
        var jsonFieldValue = AnnotationUtils.<String>parseAnnotationValueWithoutDefault(jsonField, "value");
        return jsonFieldValue == null || jsonFieldValue.isBlank() ? name : jsonFieldValue;
    }

    public static void addSubtypeDelegates(TypeSpec.Builder typeBuilder, List<? extends Element> subtypes, ClassName delegateType, Function<Element, String> fieldName) {
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        for (var subtype : subtypes) {
            var name = fieldName.apply(subtype);
            var type = ParameterizedTypeName.get(delegateType, TypeName.get(subtype.asType()));
            constructor.addParameter(type, name);
            constructor.addStatement("this.$L = $L", name, name);
            typeBuilder.addField(type, name, Modifier.PRIVATE, Modifier.FINAL);
        }
        typeBuilder.addMethod(constructor.build());
    }

    public record EnumValue(TypeName type, String accessor) {}

    public static EnumValue detectEnumValue(TypeElement typeElement) {
        for (var enclosedElement : typeElement.getEnclosedElements()) {
            if (!enclosedElement.getModifiers().contains(Modifier.PUBLIC)) continue;
            if (enclosedElement.getModifiers().contains(Modifier.STATIC)) continue;
            if (enclosedElement.getKind() != ElementKind.METHOD) continue;
            if (enclosedElement instanceof ExecutableElement executableElement && executableElement.getParameters().isEmpty()) {
                if (AnnotationUtils.isAnnotationPresent(executableElement, JsonTypes.json)) {
                    var typeName = TypeName.get(executableElement.getReturnType());
                    return new EnumValue(typeName, executableElement.getSimpleName().toString());
                }
            }
        }
        var typeName = ClassName.get(String.class);
        return new EnumValue(typeName, "toString");
    }
}
