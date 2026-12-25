package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.concurrent.CompletionStage;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.httpClientResponseMapper;

record ResponseCodeMapperData(int code, @Nullable TypeMirror type, @Nullable DeclaredType mapper) {
    TypeName responseMapperType(TypeMirror returnType) {
        if (this.mapper() != null) {
            var mapperElement = (TypeElement) this.mapper().asElement();
            if (mapperElement.getTypeParameters().isEmpty()) {
                return TypeName.get(this.mapper());
            } else {
                if (this.type() != null) {
                    var publisherParam = TypeName.get(this.type());
                    return ParameterizedTypeName.get(ClassName.get(mapperElement), publisherParam);
                } else {
                    var publisherParam = TypeName.get(returnType).box();
                    return ParameterizedTypeName.get(ClassName.get(mapperElement), publisherParam);
                }
            }
        }
        if (this.type() != null) {
            var publisherParam = TypeName.get(this.type());
            return ParameterizedTypeName.get(httpClientResponseMapper, publisherParam.box());
        } else {
            var publisherParam = TypeName.get(returnType);
            return ParameterizedTypeName.get(httpClientResponseMapper, publisherParam.box());
        }
    }

    TypeName futureResponseMapperType(TypeMirror returnType) {
        if (this.mapper() != null) {
            var mapperElement = (TypeElement) this.mapper().asElement();
            if (mapperElement.getTypeParameters().isEmpty()) {
                return TypeName.get(this.mapper());
            } else {
                if (this.type() != null) {
                    var publisherParam = TypeName.get(this.type());
                    return ParameterizedTypeName.get(ClassName.get(mapperElement), publisherParam);
                } else {
                    var publisherParam = TypeName.get(returnType);
                    return ParameterizedTypeName.get(ClassName.get(mapperElement), publisherParam);
                }
            }
        }
        if (this.type() != null) {
            var publisherParam = TypeName.get(this.type());
            return ParameterizedTypeName.get(httpClientResponseMapper, ParameterizedTypeName.get(ClassName.get(CompletionStage.class), publisherParam));
        } else {
            var publisherParam = TypeName.get(returnType);
            return ParameterizedTypeName.get(httpClientResponseMapper, ParameterizedTypeName.get(ClassName.get(CompletionStage.class), publisherParam));
        }
    }
}
