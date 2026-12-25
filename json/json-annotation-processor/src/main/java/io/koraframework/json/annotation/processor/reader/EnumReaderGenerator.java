package io.koraframework.json.annotation.processor.reader;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.json.annotation.processor.common.JsonTypes;
import io.koraframework.json.annotation.processor.common.JsonUtils;

import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

public class EnumReaderGenerator {

    public TypeSpec generateForEnum(TypeElement typeElement) {
        var typeName = ClassName.get(typeElement);
        var enumValue = JsonUtils.detectEnumValue(typeElement);

        var typeBuilder = TypeSpec.classBuilder(JsonUtils.jsonReaderName(typeElement))
            .addAnnotation(AnnotationUtils.generated(JsonReaderGenerator.class))
            .addSuperinterface(ParameterizedTypeName.get(JsonTypes.jsonReader, typeName))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addOriginatingElement(typeElement);
        var delegateType = ParameterizedTypeName.get(JsonTypes.enumJsonReader, typeName, enumValue.type().box());

        typeBuilder.addField(delegateType, "delegate", Modifier.PRIVATE, Modifier.FINAL);
        typeBuilder.addMethod(MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(ParameterizedTypeName.get(JsonTypes.jsonReader, enumValue.type().box()), "valueReader")
            .addCode("this.delegate = new $T<>($T.values(), $T::$N, valueReader);\n", JsonTypes.enumJsonReader, typeName, typeName, enumValue.accessor())
            .build());
        typeBuilder.addMethod(MethodSpec.methodBuilder("read")
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addParameter(JsonTypes.jsonParser, "__parser")
            .returns(typeName.withoutAnnotations().annotated(CommonClassNames.nullableAnnotation))
            .addAnnotation(Override.class)
            .addCode("return this.delegate.read(__parser);\n")
            .build()
        );
        return typeBuilder.build();
    }
}
