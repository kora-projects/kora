package io.koraframework.openapi.generator.javagen;

import com.palantir.javapoet.*;
import io.koraframework.openapi.generator.common.Classes;
import io.koraframework.openapi.generator.common.MediaTypes;
import org.openapitools.codegen.CodegenOperation;
import org.openapitools.codegen.CodegenResponse;
import org.openapitools.codegen.model.OperationsMap;

import javax.lang.model.element.Modifier;
import java.io.IOException;

public class ServerResponseMapperGenerator extends AbstractJavaGenerator<OperationsMap> {
    @Override
    public JavaFile generate(OperationsMap ctx) {
        var b = TypeSpec.interfaceBuilder(ctx.get("classname") + "ServerResponseMappers")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(generated());

        for (var operation : ctx.getOperations().getOperation()) {
            b.addType(buildMapper(ctx, operation));
        }

        return JavaFile.builder(apiPackage, b.build()).build();
    }

    private TypeSpec buildMapper(OperationsMap ctx, CodegenOperation operation) {
        var className = ClassName.get(ctx.get("classname") + "ServerResponseMappers", capitalize(operation.operationId) + "ApiResponseMapper");
        var responseClassName = ClassName.get(apiPackage, ctx.get("classname") + "Responses", capitalize(operation.operationId) + "ApiResponse");
        var b = TypeSpec.classBuilder(className)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addAnnotation(generated())
            .addAnnotation(Classes.defaultComponent)
            .addAnnotation(Classes.component)
            .addSuperinterface(ParameterizedTypeName.get(Classes.httpServerResponseMapper, responseClassName));
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        var hasConstructorParameters = false;
        for (var response : operation.responses) {
            if (!response.isBinary && response.dataType != null && MediaTypes.customResponseContentType(response) == null) {
                var mapperType = ParameterizedTypeName.get(Classes.httpServerResponseMapper, ParameterizedTypeName.get(Classes.httpResponseEntity, asType(response)));
                var mapperName = "response" + response.code + "Delegate";
                b.addField(mapperType, mapperName, Modifier.PRIVATE, Modifier.FINAL);
                var param = ParameterSpec.builder(mapperType, mapperName);
                if (MediaTypes.isContentJson(response.getContent()) && requiresJsonMapper(response)) {
                    param.addAnnotation(Classes.json);
                }
                constructor.addParameter(param.build());
                constructor.addStatement("this.$N = $N", mapperName, mapperName);
                hasConstructorParameters = true;
            }
        }
        if (hasConstructorParameters) {
            b.addMethod(constructor.build());
        }
        var m = MethodSpec.methodBuilder("apply")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(Override.class)
            .addParameter(Classes.httpServerRequest, "request")
            .addParameter(responseClassName, "response")
            .returns(Classes.httpServerResponse)
            .addException(IOException.class);
        if (operation.responses.size() == 1) {
            m.addCode(buildMapResponse(ctx, operation, operation.responses.getFirst(), "response"));
        } else {
            m.beginControlFlow("switch (response)");
            for (var response : operation.responses) {
                m.beginControlFlow("case $T rs -> ", responseClassName.nestedClass(capitalize(operation.operationId) + (response.isDefault ? "Default" : response.code) + "ApiResponse"));
                m.addCode(buildMapResponse(ctx, operation, response, "rs"));
                m.endControlFlow();
            }
            m.endControlFlow();
        }
        b.addMethod(m.build());
        return b.build();
    }

    private CodeBlock buildMapResponse(OperationsMap ctx, CodegenOperation operation, CodegenResponse rs, String rsName) {
        var b = CodeBlock.builder();
        var responseCode = hasDynamicStatusCode(rs)
            ? CodeBlock.of("$N.statusCode()", rsName)
            : CodeBlock.of(rs.code);
        var isEntity = !rs.isBinary && rs.dataType != null && MediaTypes.customResponseContentType(rs) == null;
        if (rs.headers.isEmpty() && isEntity) {
            b.addStatement("var entity = $T.of($L, $N.content())", Classes.httpResponseEntity, responseCode, rsName);
            b.addStatement("return this.$N.apply(request, entity)", "response" + rs.code + "Delegate");
            return b.build();
        }
        if (rs.headers.isEmpty()) {
            b.addStatement("var headers = $T.empty()", Classes.httpHeaders);
        } else {
            b.addStatement("var headers = $T.of()", Classes.httpHeaders);
            for (var header : rs.headers) {
                if (header.required) {
                    b.addStatement("headers.set($S, $N.$N())", header.baseName, rsName, header.nameInCamelCase);
                } else {
                    b.beginControlFlow("if ($N.$N() != null)", rsName, header.nameInCamelCase)
                        .addStatement("headers.set($S, $N.$N())", header.baseName, rsName, header.nameInCamelCase)
                        .endControlFlow();
                }
            }
        }
        if (rs.isBinary) {
            var contentType = rs.getContent().sequencedKeySet().getFirst();
            b.addStatement("return $T.of($L, headers, $T.of($S, $N.content()))", Classes.httpServerResponse, responseCode, Classes.httpBody, contentType, rsName);
            return b.build();
        }
        if (rs.dataType == null) {
            b.addStatement("return $T.of($L, headers)", Classes.httpServerResponse, responseCode);
            return b.build();
        }
        var customContentType = MediaTypes.customResponseContentType(rs);
        if (customContentType != null) {
            b.addStatement("return $T.of($L, headers, $T.of($S, $N.content().getBytes($T.UTF_8)))",
                Classes.httpServerResponse, responseCode, Classes.httpBody, customContentType, rsName, ClassName.get(java.nio.charset.StandardCharsets.class));
            return b.build();
        }
        b.addStatement("var entity = $T.of($L, headers, $N.content())", Classes.httpResponseEntity, responseCode, rsName);
        b.addStatement("return this.$N.apply(request, entity)", "response" + rs.code + "Delegate");
        return b.build();
    }
}
