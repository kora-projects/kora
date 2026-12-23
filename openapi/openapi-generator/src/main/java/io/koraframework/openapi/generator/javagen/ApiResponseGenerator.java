package io.koraframework.openapi.generator.javagen;

import com.palantir.javapoet.*;
import org.openapitools.codegen.CodegenResponse;
import org.openapitools.codegen.model.OperationsMap;

import javax.lang.model.element.Modifier;
import java.io.InputStream;
import java.util.*;
import java.util.stream.Collectors;

public class ApiResponseGenerator extends AbstractJavaGenerator<OperationsMap> {
    private static final ClassName STREAMING_RESPONSE = ClassName.get("io.koraframework.http.client.common.response", "HttpClientStreamingResponse");

    @Override
    public JavaFile generate(OperationsMap ctx) {
        var className = ClassName.get(apiPackage, ctx.get("classname") + "Responses");
        var b = TypeSpec.interfaceBuilder(className)
            .addAnnotation(generated())
            .addModifiers(Modifier.PUBLIC);
        for (var operation : ctx.getOperations().getOperation()) {
            var responseClassName = className.nestedClass(capitalize(operation.operationId) + "ApiResponse");
            var streamingOperation = operation.responses.stream().anyMatch(this::hasStreamingBody);
            if (operation.responses.size() == 1) {
                b.addType(response(responseClassName, operation.responses.getFirst(), null, streamingOperation));
            } else {
                var t = TypeSpec.interfaceBuilder(responseClassName)
                    .addAnnotation(generated())
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.SEALED);
                if (streamingOperation) {
                    t.addSuperinterface(STREAMING_RESPONSE);
                }
                var sharedResponses = params.codegenMode.isClient()
                    ? sharedResponses(ctx, responseClassName, operation.responses)
                    : Map.<String, SharedResponse>of();
                for (var sharedResponse : sharedResponses.values()) {
                    t.addType(sharedResponse.type);
                }
                for (var response : operation.responses) {
                    var codeResponseName = responseClassName.nestedClass(capitalize(operation.operationId) + (response.isDefault ? "Default" : response.code) + "ApiResponse");
                    var sharedResponse = response.dataType == null
                        ? null
                        : sharedResponses.get(response.dataType);
                    t.addType(response(codeResponseName, response, sharedResponse, streamingOperation));
                }
                b.addType(t.build());
            }
        }

        return JavaFile.builder(apiPackage, b.build()).build();
    }

    private TypeSpec response(ClassName name, CodegenResponse response, SharedResponse sharedResponse, boolean streamingOperation) {
        var t = TypeSpec.recordBuilder(name)
            .addAnnotation(generated())
            .addJavadoc("$L (status code $L)", response.message, response.code)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC);
        if (name.enclosingClassName().enclosingClassName() != null) {
            t.addSuperinterface(sharedResponse == null ? name.enclosingClassName() : sharedResponse.className);
        }
        var c = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        if (hasDynamicStatusCode(response)) {
            c.addParameter(TypeName.INT, "statusCode");
        }
        if (response.dataType != null) {
            c.addParameter(asType(response), "content");
        }
        if (hasStreamingBody(response)) {
            if (name.enclosingClassName().enclosingClassName() == null) {
                t.addSuperinterface(STREAMING_RESPONSE);
            }
            t.addMethod(MethodSpec.methodBuilder("streamingBody")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(InputStream.class)
                .addStatement("return this.content")
                .build());
        }
        var headerNames = response.headers.stream().map(header -> header.nameInCamelCase).collect(Collectors.toSet());
        for (var header : response.headers) {
            var headerName = header.nameInCamelCase;
            if (streamingOperation && (headerName.equals("close") || headerName.equals("streamingBody"))) {
                var base = headerName + "Header";
                headerName = base;
                for (int suffix = 2; !headerNames.add(headerName); suffix++) {
                    headerName = base + suffix;
                }
            }
            c.addParameter(ClassName.get(String.class), headerName);
        }

        if (sharedResponse != null && sharedResponse.statusCodeMethod != null && (!hasDynamicStatusCode(response) || !"statusCode".equals(sharedResponse.statusCodeMethod))) {
            var method = MethodSpec.methodBuilder(sharedResponse.statusCodeMethod)
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(TypeName.INT);
            if (hasDynamicStatusCode(response)) {
                method.addStatement("return this.statusCode");
            } else {
                method.addStatement("return $L", response.code);
            }
            t.addMethod(method.build());
        }
        return t.recordConstructor(c.build()).build();
    }

    private boolean hasStreamingBody(CodegenResponse response) {
        return params.codegenMode.isClient() && response.dataType != null && asType(response).equals(ClassName.get(InputStream.class));
    }

    private Map<String, SharedResponse> sharedResponses(OperationsMap ctx, ClassName responseClassName, List<CodegenResponse> responses) {
        var responseByDataType = responses.stream()
            .filter(response -> response.dataType != null)
            .collect(Collectors.groupingBy(response -> response.dataType, LinkedHashMap::new, Collectors.toList()));
        var result = new HashMap<String, SharedResponse>();
        for (var entry : responseByDataType.entrySet()) {
            if (entry.getValue().size() < 2) {
                continue;
            }
            var dataType = entry.getKey();
            var contentType = asType(entry.getValue().getFirst());
            var className = responseClassName.nestedClass(responseClassName.simpleName().replaceAll("ApiResponse$", "") + sanitizeSharedResponseName(dataType) + "ApiResponse");
            var type = TypeSpec.interfaceBuilder(className)
                .addAnnotation(generated())
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.SEALED)
                .addSuperinterface(responseClassName)
                .addMethod(MethodSpec.methodBuilder("content")
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .returns(contentType)
                    .build())
                .addMethod(MethodSpec.methodBuilder("statusCode")
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .returns(TypeName.INT)
                    .build());
            result.put(dataType, new SharedResponse(className, type.build(), "statusCode"));
        }
        return result;
    }

    private static String sanitizeSharedResponseName(String dataType) {
        var name = dataType.replaceAll("[^a-zA-Z0-9]", "");
        if (name.isBlank()) {
            return "Content";
        }
        return capitalize(name);
    }

    private record SharedResponse(ClassName className, TypeSpec type, String statusCodeMethod) {}
}
