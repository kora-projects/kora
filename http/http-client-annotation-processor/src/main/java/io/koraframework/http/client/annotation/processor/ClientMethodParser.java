package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.*;

final class ClientMethodParser {

    // accessors that the generated config interface inherits from DeclarativeHttpClientConfig
    private static final Set<String> RESERVED_METHOD_NAMES = Set.of("url", "telemetry", "requestTimeout");

    private final Elements elements;
    private final Types types;

    ClientMethodParser(ProcessingEnvironment processingEnv) {
        this.elements = processingEnv.getElementUtils();
        this.types = processingEnv.getTypeUtils();
    }

    List<MethodData> parseMethods(TypeElement element) {
        var result = new ArrayList<MethodData>();
        for (var enclosedElement : elements.getAllMembers(element)) {
            if (enclosedElement.getKind() != ElementKind.METHOD) {
                continue;
            }
            var method = (ExecutableElement) enclosedElement;
            if (method.getModifiers().contains(Modifier.DEFAULT) || method.getModifiers().contains(Modifier.STATIC)) {
                continue;
            }
            if (method.getEnclosingElement().toString().equals("java.lang.Object")) {
                continue;
            }
            if (result.stream().anyMatch(n -> n.element().equals(method))) {
                continue;
            }
            var methodName = method.getSimpleName().toString();
            if (RESERVED_METHOD_NAMES.contains(methodName)) {
                throw new ProcessingErrorException(reservedMethodNameError(element, methodName), method);
            }
            if (result.stream().anyMatch(n -> n.element().getSimpleName().contentEquals(methodName))) {
                throw new ProcessingErrorException(overloadedMethodError(element, methodName), method);
            }
            var methodType = (ExecutableType) types.asMemberOf((DeclaredType) element.asType(), method);
            var parameters = new ArrayList<Parameter>();
            for (int i = 0; i < method.getParameters().size(); i++) {
                var parameter = Parameter.parse(method, i);
                parameters.add(parameter);
            }
            var returnType = TypeName.get(methodType.getReturnType());
            var responseCodeMappers = this.parseMapperData(method);

            var responseMapper = CommonUtils.parseMapping(method).getMapping(httpClientResponseMapper);
            result.add(new MethodData(method, methodType, returnType, responseMapper, responseCodeMappers, parameters));
        }
        return result;
    }

    private static String reservedMethodNameError(TypeElement client, String methodName) {
        return """
            HTTP client method name is reserved:
              %s.%s

            Problem:
              Per-method config is generated as an accessor named after the method, and '%s' is already a client-level config property.

            Fix:
              Rename the method; the route path does not depend on the method name.
            """.formatted(client.getSimpleName(), methodName, methodName);
    }

    private static String overloadedMethodError(TypeElement client, String methodName) {
        return """
            HTTP client methods can't be overloaded:
              %s.%s

            Problem:
              Method '%s' is declared more than once, but generated fields and per-method config are keyed by the method name.

            Fix:
              Give each HTTP client method a unique name.
            """.formatted(client.getSimpleName(), methodName, methodName);
    }

    private List<ResponseCodeMapperData> parseMapperData(ExecutableElement element) {
        var annotations = AnnotationUtils.findAnnotations(element, responseCodeMapper, responseCodeMappers);
        if (annotations.isEmpty()) {
            return List.of();
        }
        return annotations.stream()
            .map(a -> this.parseMapperData(element, a))
            .toList();
    }

    private ResponseCodeMapperData parseMapperData(ExecutableElement method, AnnotationMirror annotation) {
        var code = Objects.requireNonNull(AnnotationUtils.<Integer>parseAnnotationValueWithoutDefault(annotation, "code"));
        var type = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(annotation, "type");
        var mapper = AnnotationUtils.<DeclaredType>parseAnnotationValueWithoutDefault(annotation, "mapper");
        if (mapper == null && type == null) {
            var returnType = method.getReturnType();
            if (returnType.getKind() == TypeKind.VOID) {
                returnType = elements.getTypeElement("java.lang.Void").asType();
            }
            return new ResponseCodeMapperData(code, null, null);
        }
        return new ResponseCodeMapperData(code, type, mapper);
    }
}
