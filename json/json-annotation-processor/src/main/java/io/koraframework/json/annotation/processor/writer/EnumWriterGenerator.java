package io.koraframework.json.annotation.processor.writer;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.json.annotation.processor.JsonTypes;
import io.koraframework.json.annotation.processor.JsonUtils;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

public class EnumWriterGenerator {

    public TypeSpec generateEnumWriter(TypeElement typeElement) {
        var typeName = ClassName.get(typeElement);
        var typeBuilder = TypeSpec.classBuilder(JsonUtils.jsonWriterName(typeElement))
            .addAnnotation(AnnotationUtils.generated(JsonWriterGenerator.class))
            .addSuperinterface(ParameterizedTypeName.get(JsonTypes.jsonWriter, typeName))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addOriginatingElement(typeElement);
        var enumValue = this.detectValueType(typeElement);
        this.rejectIgnoredWriterMethods(typeElement, enumValue);
        var delegateType = ParameterizedTypeName.get(JsonTypes.enumJsonWriter, typeName, enumValue.type.box());

        typeBuilder.addField(delegateType, "delegate", Modifier.PRIVATE, Modifier.FINAL);
        typeBuilder.addMethod(MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(ParameterizedTypeName.get(JsonTypes.jsonWriter, enumValue.type.box()), "valueWriter")
            .addCode("this.delegate = new $T<>($T.values(), $T::$N, valueWriter);\n", JsonTypes.enumJsonWriter, typeName, typeName, enumValue.accessor)
            .build());
        typeBuilder.addMethod(MethodSpec.methodBuilder("write")
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addParameter(JsonTypes.jsonGenerator, "_gen")
            .addParameter(ParameterSpec.builder(typeName.withoutAnnotations().annotated(CommonClassNames.nullableAnnotation), "_object").build())
            .addAnnotation(Override.class)
            .addCode("this.delegate.write(_gen, _object);\n")
            .build()
        );
        return typeBuilder.build();
    }

    record EnumValue(TypeName type, String accessor) {}

    private EnumValue detectValueType(TypeElement typeElement) {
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

    private void rejectIgnoredWriterMethods(TypeElement typeElement, EnumValue enumValue) {
        for (var enclosedElement : typeElement.getEnclosedElements()) {
            if (enclosedElement.getKind() != ElementKind.METHOD) continue;
            if (!AnnotationUtils.isAnnotationPresent(enclosedElement, JsonTypes.jsonWriterAnnotation)) continue;
            var method = (ExecutableElement) enclosedElement;
            if (method.getParameters().isEmpty() && method.getSimpleName().contentEquals(enumValue.accessor)) continue;
            var enumHasWriter = AnnotationUtils.isAnnotationPresent(typeElement, JsonTypes.json) || AnnotationUtils.isAnnotationPresent(typeElement, JsonTypes.jsonWriterAnnotation);
            throw new ProcessingErrorException("""
                @JsonWriter can't be used on a method of an enum:
                  %s#%s

                Problem:
                  The JSON value of an enum comes from its method annotated with @Json, or from toString() when there is none.
                  This enum would be written as the result of %s(), and the @JsonWriter method would be ignored.

                Hint:
                  @Json on a method defines the value for both writing and reading. If the enum has a @JsonReader factory method, reading goes through that method.

                Fix:
                  Remove @JsonWriter and annotate a public instance method without parameters that returns the JSON value with @Json.
                  %s
                """.formatted(typeElement, method, enumValue.accessor, enumHasWriter ? "" : "Annotate the enum itself with @Json too, otherwise no JsonWriter is generated for it.").stripTrailing(), method);
        }
    }
}
