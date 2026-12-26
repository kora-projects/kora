package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.TypeSpec;

import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

final class MapperFields {

    private MapperFields() {}

    static CodeBlock reference(TypeSpec.Builder builder, MethodData methodData, String mapperName) {
        if (!findMapperField(builder, mapperName).modifiers().contains(Modifier.STATIC)) {
            return CodeBlock.of("this");
        }
        var client = (TypeElement) methodData.element().getEnclosingElement();
        return CodeBlock.of("$T", ClassName.get(ClassName.get(client).packageName(), HttpClientUtils.clientName(client)));
    }

    private static FieldSpec findMapperField(TypeSpec.Builder builder, String mapperName) {
        for (var fieldSpec : builder.build().fieldSpecs()) { // todo find a better way
            if (fieldSpec.name().equals(mapperName)) {
                return fieldSpec;
            }
        }
        throw new IllegalStateException("Kora internal error: HTTP client generator can't find mapper field: " + mapperName);
    }
}
