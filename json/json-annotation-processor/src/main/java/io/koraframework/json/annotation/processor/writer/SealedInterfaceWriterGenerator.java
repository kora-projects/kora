package io.koraframework.json.annotation.processor.writer;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.json.annotation.processor.common.JsonTypes;
import io.koraframework.json.annotation.processor.common.JsonUtils;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Types;
import java.util.List;

import static io.koraframework.annotation.processor.common.CommonUtils.decapitalize;

public class SealedInterfaceWriterGenerator {
    private final Types types;

    public SealedInterfaceWriterGenerator(ProcessingEnvironment processingEnvironment) {
        this.types = processingEnvironment.getTypeUtils();
    }

    public TypeSpec generateSealedWriter(TypeElement jsonElement, List<? extends Element> jsonElements) {
        var typeBuilder = TypeSpec.classBuilder(JsonUtils.jsonWriterName(jsonElement))
            .addAnnotation(AnnotationUtils.generated(SealedInterfaceWriterGenerator.class))
            .addSuperinterface(ParameterizedTypeName.get(JsonTypes.jsonWriter, TypeName.get(jsonElement.asType())))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addOriginatingElement(jsonElement);
        JsonUtils.addSubtypeDelegates(typeBuilder, jsonElements, JsonTypes.jsonWriter, this::getWriterFieldName);


        for (var typeParameter : jsonElement.getTypeParameters()) {
            typeBuilder.addTypeVariable(TypeVariableName.get(typeParameter));
        }


        var method = MethodSpec.methodBuilder("write")
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addParameter(JsonTypes.jsonGenerator, "_gen")
            .addParameter(ParameterSpec.builder(TypeName.get(jsonElement.asType()).annotated(CommonClassNames.nullableAnnotation), "_object").build())
            .addAnnotation(Override.class);
        method.beginControlFlow("if (_object == null)")
            .addStatement("_gen.writeNull()");
        for (var elem : jsonElements) {
            var writerName = getWriterFieldName(elem);
            var elemErasure = types.erasure(elem.asType());
            method.nextControlFlow("else if (_object instanceof $T _o)", elemErasure)
                .addStatement("$L.write(_gen, _o)", writerName);
        }
        method.nextControlFlow("else")
            .addStatement("throw new $T($S)", IllegalStateException.class, "Unsupported class")
            .endControlFlow();
        typeBuilder.addMethod(method.build());
        return typeBuilder.build();
    }

    private String getWriterFieldName(Element elem) {
        return decapitalize(elem.getSimpleName().toString() + "Writer");
    }
}
