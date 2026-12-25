package io.koraframework.http.client.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.TagUtils;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.net.URI;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Predicate;

import static io.koraframework.http.client.annotation.processor.HttpClientClassNames.*;

final class ClientConstructorGenerator {

    private final Elements elements;
    private final Types types;

    ClientConstructorGenerator(ProcessingEnvironment processingEnv) {
        this.elements = processingEnv.getElementUtils();
        this.types = processingEnv.getTypeUtils();
    }

    MethodSpec buildConstructor(TypeSpec.Builder tb, TypeElement element, List<MethodData> methods) {
        var parameterConverters = ParameterConverters.parse(methods);

        var packageName = this.elements.getPackageOf(element).getQualifiedName().toString();
        var configClassName = HttpClientUtils.configName(element);
        var annotation = Objects.requireNonNull(AnnotationUtils.findAnnotation(element, httpClientAnnotation));
        var configPath = AnnotationUtils.<String>parseAnnotationValueWithoutDefault(AnnotationUtils.findAnnotation(element, httpClientAnnotation), "value");
        if (configPath == null || configPath.isBlank()) {
            var lowercaseName = new StringBuilder(element.getSimpleName());
            lowercaseName.setCharAt(0, Character.toLowerCase(lowercaseName.charAt(0)));
            configPath = "httpClient." + lowercaseName;
        }
        var telemetryTag = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(annotation, "telemetryTag");
        var httpClientTag = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(annotation, "httpClientTag");
        var clientParameter = ParameterSpec.builder(httpClient, "httpClient");
        if (httpClientTag != null) {
            clientParameter.addAnnotation(TagUtils.makeAnnotationSpec(httpClientTag));
        }
        var telemetryParameter = ParameterSpec.builder(httpClientTelemetryFactory, "telemetryFactory");
        if (telemetryTag != null) {
            telemetryParameter.addAnnotation(TagUtils.makeAnnotationSpec(telemetryTag));
        }
        record Interceptor(TypeName type, @Nullable AnnotationSpec tag) {}
        var interceptorParser = (Function<AnnotationMirror, Interceptor>) a -> {
            var interceptorType = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(a, "value");
            var interceptorTypeName = ClassName.get(Objects.requireNonNull(interceptorType));
            var interceptorTag = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(a, "tag");
            var interceptorTagAnnotationSpec = TagUtils.makeAnnotationSpec(interceptorTag);
            return new Interceptor(interceptorTypeName, interceptorTagAnnotationSpec);
        };

        var classInterceptors = AnnotationUtils.findAnnotations(element, interceptWithClassName, interceptWithContainerClassName)
            .stream()
            .map(interceptorParser)
            .toList();
        var interceptorsCounter = 0;
        var addedInterceptorsMap = new HashMap<Interceptor, String>();
        var builder = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(clientParameter.build())
            .addParameter(ClassName.get(packageName, configClassName), "config")
            .addParameter(telemetryParameter.build());
        for (var entry : parameterConverters.entrySet()) {
            var readerName = entry.getKey();
            var parameterizedTypeName = entry.getValue();
            tb.addField(parameterizedTypeName, readerName, Modifier.PRIVATE, Modifier.FINAL);
            builder.addParameter(parameterizedTypeName, readerName);
            builder.addStatement("this.$1L = $1L", readerName);
        }
        builder.addStatement("this.rootUrl = $T.requireNonNull(config.url())", Objects.class);

        for (var classInterceptor : classInterceptors) {
            if (addedInterceptorsMap.containsKey(classInterceptor)) {
                continue;
            }
            var name = "$interceptor" + (interceptorsCounter + 1);
            var p = ParameterSpec.builder(classInterceptor.type, name);
            if (classInterceptor.tag != null) {
                p.addAnnotation(classInterceptor.tag);
            }
            var parameter = p.build();
            builder.addParameter(parameter);
            addedInterceptorsMap.put(classInterceptor, name);
            interceptorsCounter++;
        }
        classInterceptors = new ArrayList<>(classInterceptors);
        Collections.reverse(classInterceptors);

        for (var methodData : methods) {
            var method = methodData.element();
            var methodInterceptors = AnnotationUtils.findAnnotations(methodData.element(), interceptWithClassName, interceptWithContainerClassName)
                .stream()
                .map(interceptorParser)
                .filter(Predicate.not(classInterceptors::contains))
                .distinct()
                .toList();
            for (var parameter : methodData.parameters()) {
                if (parameter instanceof Parameter.BodyParameter bodyParameter) {
                    var requestMapperType = bodyParameter.mapper() != null && bodyParameter.mapper().mapperClass() != null
                        ? TypeName.get(bodyParameter.mapper().mapperClass())
                        : ParameterizedTypeName.get(httpClientRequestMapper, TypeName.get(methodData.parameterType(bodyParameter.parameter())).box());
                    var paramName = method.getSimpleName() + "RequestMapper";
                    tb.addField(requestMapperType, paramName, Modifier.PRIVATE, Modifier.FINAL);
                    var tags = bodyParameter.mapper() != null
                        ? bodyParameter.mapper().toTagAnnotation()
                        : null;
                    var constructorParameter = ParameterSpec.builder(requestMapperType, paramName);
                    if (tags != null) {
                        constructorParameter.addAnnotation(tags);
                    }
                    builder.addParameter(constructorParameter.build());
                    builder.addStatement("this.$L = $L", paramName, paramName);
                }
            }
            var returnType = methodData.type().getReturnType();
            if (methodData.codeMappers().isEmpty()) {
                var responseMapperName = method.getSimpleName() + "ResponseMapper";
                if (methodData.responseMapper() != null && methodData.responseMapper().mapperClass() != null && CommonUtils.hasDefaultConstructorAndFinal(this.types, methodData.responseMapper().mapperClass())) {
                    var responseMapperTypeElement = (TypeElement) ((DeclaredType) methodData.responseMapper().mapperClass()).asElement();
                    var mapperClassName = ClassName.get(responseMapperTypeElement);
                    var b = !responseMapperTypeElement.getTypeParameters().isEmpty()
                        ? FieldSpec.builder(ParameterizedTypeName.get(mapperClassName, TypeName.get(returnType).box()), responseMapperName)
                        .initializer(CodeBlock.of("new $T<>()", mapperClassName))
                        : FieldSpec.builder(mapperClassName, responseMapperName)
                        .initializer(CodeBlock.of("new $T()", mapperClassName));
                    var responseMapperField = b.addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL).build();
                    tb.addField(responseMapperField);
                } else {
                    var isVoid = returnType.getKind() == TypeKind.VOID;
                    var isFutureOfVoid = (CommonUtils.isCompletionStage(returnType) || CommonUtils.isMono(returnType))
                                         && returnType instanceof DeclaredType dt
                                         && dt.getTypeArguments().get(0).toString().equals("java.lang.Void");
                    if (!isVoid && !isFutureOfVoid) {
                        final TypeName responseMapperType;
                        if (methodData.responseMapper() != null && methodData.responseMapper().mapperClass() != null) {
                            responseMapperType = TypeName.get(methodData.responseMapper().mapperClass());
                        } else if (CommonUtils.isMono(returnType) || CommonUtils.isCompletionStage(returnType)) {
                            responseMapperType = ParameterizedTypeName.get(
                                httpClientResponseMapper,
                                ParameterizedTypeName.get(
                                    ClassName.get(CompletionStage.class),
                                    ((ParameterizedTypeName) methodData.returnType()).typeArguments().get(0)
                                )
                            );
                        } else {
                            responseMapperType = ParameterizedTypeName.get(
                                httpClientResponseMapper,
                                methodData.returnType().box()
                            );
                        }

                        var responseMapperParameter = ParameterSpec.builder(responseMapperType, responseMapperName);
                        var responseMapperTags = methodData.responseMapper() != null
                            ? methodData.responseMapper().toTagAnnotation()
                            : null;
                        if (responseMapperTags != null) {
                            responseMapperParameter.addAnnotation(responseMapperTags);
                        }
                        tb.addField(responseMapperType, responseMapperName, Modifier.PRIVATE, Modifier.FINAL);
                        builder.addParameter(responseMapperParameter.build());
                        builder.addStatement("this.$L = $L", responseMapperName, responseMapperName);
                    }
                }
            } else {
                for (var codeMapper : methodData.codeMappers()) {
                    var responseMapperName = "" + method.getSimpleName() + (codeMapper.code() > 0 ? codeMapper.code() : "Default") + "ResponseMapper";
                    if (codeMapper.mapper() != null && CommonUtils.hasDefaultConstructorAndFinal(this.types, codeMapper.mapper())) {
                        var mapperTypeElement = (TypeElement) codeMapper.mapper().asElement();
                        var mapperTypeName = ClassName.get(mapperTypeElement);
                        var b = mapperTypeElement.getTypeParameters().isEmpty()
                            ? FieldSpec.builder(mapperTypeName, responseMapperName)
                            .initializer(CodeBlock.of("new $T()", mapperTypeName))
                            : FieldSpec.builder(ParameterizedTypeName.get(mapperTypeName, TypeName.get(returnType).box()), responseMapperName)
                            .initializer(CodeBlock.of("new $T<>()", mapperTypeName));
                        var responseMapperField = b.addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL).build();
                        tb.addField(responseMapperField);
                    } else {
                        var responseMapperType = CommonUtils.isMono(returnType) || CommonUtils.isCompletionStage(returnType)
                            ? codeMapper.futureResponseMapperType(((DeclaredType) returnType).getTypeArguments().get(0))
                            : codeMapper.responseMapperType(returnType);
                        var responseMapperParameter = ParameterSpec.builder(responseMapperType, responseMapperName);
                        var responseMapperTags = methodData.responseMapper() != null
                            ? methodData.responseMapper().toTagAnnotation()
                            : null;
                        if (responseMapperTags != null) {
                            responseMapperParameter.addAnnotation(responseMapperTags);
                        }
                        tb.addField(responseMapperType, responseMapperName, Modifier.PRIVATE, Modifier.FINAL);
                        builder.addParameter(responseMapperParameter.build());
                        builder.addStatement("this.$L = $L", responseMapperName, responseMapperName);
                    }
                }
            }
            var name = method.getSimpleName();
            var operationConfigName = name + "OperationConfig";
            var httpRoute = AnnotationUtils.findAnnotation(method, HttpClientClassNames.httpRoute);
            var httpPath = AnnotationUtils.parseAnnotationValueWithoutDefault(httpRoute, "path");
            builder.addCode("var $L = config.apply(httpClient, $S, $T.class, $S, config.$L(), telemetryFactory, $S);\n", operationConfigName, configPath, element, name, name, httpPath);
            builder.addCode("this.$LUriTemplate = $L.url();\n", name, operationConfigName);
            var hasUriParameters = methodData.parameters().stream().anyMatch(p -> p instanceof Parameter.QueryParameter || p instanceof Parameter.PathParameter);
            if (!hasUriParameters) {
                builder.addCode("this.$LUri = $T.create($L.url());\n", name, URI.class, operationConfigName);
            }
            builder.addCode("this.$LClient = $L.client()", name, operationConfigName);
            if (!methodInterceptors.isEmpty() || !classInterceptors.isEmpty()) {
                builder.addCode("\n");
                for (var methodInterceptor : methodInterceptors) {
                    if (addedInterceptorsMap.containsKey(methodInterceptor)) {
                        continue;
                    }
                    var interceptorName = "$interceptor" + (interceptorsCounter + 1);
                    var p = ParameterSpec.builder(methodInterceptor.type, interceptorName);
                    if (methodInterceptor.tag != null) {
                        p.addAnnotation(methodInterceptor.tag);
                    }
                    var parameter = p.build();
                    builder.addParameter(parameter);
                    addedInterceptorsMap.put(methodInterceptor, interceptorName);
                    interceptorsCounter++;
                }
                methodInterceptors = new ArrayList<>(methodInterceptors);
                Collections.reverse(methodInterceptors);
                for (var methodInterceptor : methodInterceptors) {
                    var interceptorName = addedInterceptorsMap.get(methodInterceptor);
                    builder.addCode("  .with($L)\n", interceptorName);
                }
                for (var classInterceptor : classInterceptors) {
                    var interceptorName = addedInterceptorsMap.get(classInterceptor);
                    builder.addCode("  .with($L)\n", interceptorName);
                }
            }
            builder.addCode(";\n");
            builder.addCode("this.$LRequestTimeout = $L.requestTimeout();\n", name, operationConfigName);
        }

        return builder.build();
    }
}
