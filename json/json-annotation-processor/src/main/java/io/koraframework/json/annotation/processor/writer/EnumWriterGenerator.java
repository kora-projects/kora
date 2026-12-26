package io.koraframework.json.annotation.processor.writer;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.json.annotation.processor.common.JsonTypes;
import io.koraframework.json.annotation.processor.common.JsonUtils;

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
        var enumValue = JsonUtils.detectEnumValue(typeElement);
        var delegateType = ParameterizedTypeName.get(JsonTypes.enumJsonWriter, typeName, enumValue.type().box());

        typeBuilder.addField(delegateType, "delegate", Modifier.PRIVATE, Modifier.FINAL);
        typeBuilder.addMethod(MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(ParameterizedTypeName.get(JsonTypes.jsonWriter, enumValue.type().box()), "valueWriter")
            .addCode("this.delegate = new $T<>($T.values(), $T::$N, valueWriter);\n", JsonTypes.enumJsonWriter, typeName, typeName, enumValue.accessor())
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
}
