package io.koraframework.openapi.generator.javagen;

import com.palantir.javapoet.*;
import org.openapitools.codegen.CodegenOperation;
import org.openapitools.codegen.CodegenResponse;
import org.openapitools.codegen.model.OperationsMap;

import javax.lang.model.element.Modifier;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static io.koraframework.openapi.generator.CodegenParams.ClientResponseMode.SUCCESSFUL;
import static io.koraframework.openapi.generator.KoraCodegen.isContentJson;

public class ClientResponseMapperGenerator extends AbstractJavaGenerator<OperationsMap> {
    @Override
    public JavaFile generate(OperationsMap ctx) {
        var className = ClassName.get(apiPackage, ctx.get("classname") + "ClientResponseMappers");
        var b = TypeSpec.interfaceBuilder(className)
            .addAnnotation(generated())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC);
        for (var operation : ctx.getOperations().getOperation()) {
            for (var response : operation.responses) {
                b.addType(responseMapper(ctx, className, operation, response));
            }
            var ranges = operation.responses.stream()
                .filter(io.koraframework.openapi.generator.AbstractGenerator::isRangeCode)
                .sorted(Comparator.comparingInt(r -> rangeCodeLowerBound(r.code)))
                .toList();
            if (!ranges.isEmpty() && !usesStreamingOperationMapper(operation)) {
                var defaultResponse = operation.responses.stream()
                    .filter(r -> r.isDefault)
                    .findFirst()
                    .orElse(null);
                b.addType(defaultCodeMapper(ctx, className, operation, ranges, defaultResponse));
            }
            if (usesStreamingOperationMapper(operation) || usesSuccessfulResponseMapper(ctx, operation)) {
                b.addType(operationResponseMapper(ctx, className, operation));
            }
        }

        return JavaFile.builder(apiPackage, b.build()).build();
    }

    /**
     * Builds the aggregate mapper registered as {@code @ResponseCodeMapper(code = DEFAULT, ...)} whenever
     * an operation declares status-code ranges ({@code 4XX}, {@code 5XX}, ...). Exact codes are still
     * registered directly; every other code reaches this mapper, which dispatches on the actual status
     * to the matching per-range mapper, falling back to the OpenAPI {@code default} response mapper or,
     * if none was declared, throwing like the runtime does for unmatched codes.
     */
    private TypeSpec defaultCodeMapper(OperationsMap ctx, ClassName mappers, CodegenOperation operation, List<CodegenResponse> ranges, CodegenResponse defaultResponse) {
        var op = capitalize(operation.operationId);
        TypeName responseType = rawResponseEntityType(operation) != null ? rawResponseEntityType(operation) : fullResponseType(ctx, operation);
        var className = mappers.nestedClass(op + "DefaultCodeApiResponseMapper");
        var b = TypeSpec.classBuilder(className)
            .addAnnotation(generated())
            .addAnnotation(Classes.defaultComponent)
            .addAnnotation(Classes.component)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addSuperinterface(ParameterizedTypeName.get(Classes.httpClientResponseMapper, responseType));

        record Delegate(String field, ClassName type) {}
        var delegates = new ArrayList<Delegate>();
        for (var range : ranges) {
            delegates.add(new Delegate("mapper" + range.code, mappers.nestedClass(op + range.code + "ApiResponseMapper")));
        }
        if (defaultResponse != null) {
            delegates.add(new Delegate("mapperDefault", mappers.nestedClass(op + defaultResponse.code + "ApiResponseMapper")));
        }

        var constructor = MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC);
        for (var delegate : delegates) {
            b.addField(delegate.type(), delegate.field(), Modifier.PRIVATE, Modifier.FINAL);
            constructor.addParameter(delegate.type(), delegate.field());
            constructor.addStatement("this.$N = $N", delegate.field(), delegate.field());
        }
        b.addMethod(constructor.build());

        var apply = MethodSpec.methodBuilder("apply")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(Override.class)
            .returns(responseType)
            .addParameter(Classes.httpClientResponse, "response")
            .addException(IOException.class)
            .addStatement("var code = response.code()");
        for (var range : ranges) {
            apply.beginControlFlow("if (code >= $L && code < $L)", rangeCodeLowerBound(range.code), rangeCodeUpperBound(range.code))
                .addStatement("return this.$N.apply(response)", "mapper" + range.code)
                .endControlFlow();
        }
        if (defaultResponse != null) {
            apply.addStatement("return this.mapperDefault.apply(response)");
        } else {
            apply.addStatement("throw $T.fromResponse(response)", Classes.httpClientResponseException);
        }
        b.addMethod(apply.build());
        return b.build();
    }

    private TypeSpec responseMapper(OperationsMap ctx, ClassName mappers, CodegenOperation operation, CodegenResponse response) {
        TypeName responseType = hasStreamingBody(response) ? rawResponseEntityType(operation) : fullResponseType(ctx, operation);
        var className = mappers.nestedClass(capitalize(operation.operationId) + response.code + "ApiResponseMapper");
        var b = TypeSpec.classBuilder(className)
            .addAnnotation(generated())
            .addAnnotation(Classes.defaultComponent)
            .addAnnotation(Classes.component)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addSuperinterface(ParameterizedTypeName.get(Classes.httpClientResponseMapper, responseType));
        MethodSpec.Builder constructor = null;
        if (response.dataType != null) {
            var mapperType = ParameterizedTypeName.get(Classes.httpClientResponseMapper, asType(response));
            b.addField(mapperType, "delegate", Modifier.PRIVATE, Modifier.FINAL);
            var mapperParam = ParameterSpec.builder(mapperType, "delegate");
            if (usesOperationObjectMapper(response)) {
                mapperParam.addAnnotation(AnnotationSpec.builder(Classes.tag)
                    .addMember("value", "$T.class", responseType)
                    .build());
            } else if (isContentJson(response.getContent()) && requiresJsonMapper(response)) {
                mapperParam.addAnnotation(jsonAnnotation());
            }
            constructor = MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(mapperParam.build())
                .addStatement("this.delegate = delegate");
        }

        var apply = MethodSpec.methodBuilder("apply")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(Override.class)
            .returns(responseType)
            .addParameter(Classes.httpClientResponse, "response")
            .addException(IOException.class);

        for (var header : response.headers) {
            apply.addStatement("var $N = response.headers().getFirst($S)", header.name, header.baseName);
            if (header.required) {
                apply.beginControlFlow("if ($N == null)", header.name)
                    .addStatement("throw new $T($S)", NullPointerException.class, "%s header is required, but was null".formatted(header.baseName))
                    .endControlFlow();
            }
        }
        if (response.dataType != null) {
            apply.addStatement("var content = this.delegate.apply(response)");
        }


        if (constructor != null) {
            b.addMethod(constructor.build());
        }
        if (hasStreamingBody(response)) {
            return b.addMethod(apply.addStatement("return $T.of(response.code(), response.headers(), content)", Classes.httpResponseEntity).build()).build();
        }
        var responseWithCodeType = responseWithCodeType(ctx, operation, response);
        var newArgs = CodeBlock.builder();
        if (hasDynamicStatusCode(response)) {
            newArgs.add("response.code()");
        }
        if (response.dataType != null) {
            if (!newArgs.isEmpty()) {
                newArgs.add(", ");
            }
            newArgs.add("content");
        }
        for (var header : response.headers) {
            if (!newArgs.isEmpty()) {
                newArgs.add(", ");
            }
            newArgs.add(header.name);
        }

        return b.addMethod(apply.addStatement("return new $T($L)", responseWithCodeType, newArgs.build()).build()).build();
    }

    private TypeSpec operationResponseMapper(OperationsMap ctx, ClassName mappers, CodegenOperation operation) {
        var returnType = clientReturnType(ctx, operation);
        var exceptionMode = params.clientResponseMode == SUCCESSFUL;
        var className = mappers.nestedClass(capitalize(operation.operationId) + (exceptionMode ? "SuccessfulResponseMapper" : "StreamingResponseMapper"));
        var b = TypeSpec.classBuilder(className)
            .addAnnotation(generated())
            .addAnnotation(Classes.defaultComponent)
            .addAnnotation(Classes.component)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addSuperinterface(ParameterizedTypeName.get(Classes.httpClientResponseMapper, returnType));
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        for (var response : operation.responses) {
            var mapperType = responseMapperClassName(mappers, operation, response);
            var fieldName = responseMapperFieldName(operation, response);
            b.addField(mapperType, fieldName, Modifier.PRIVATE, Modifier.FINAL);
            constructor.addParameter(mapperType, fieldName);
            constructor.addStatement("this.$N = $N", fieldName, fieldName);
        }
        b.addMethod(constructor.build());

        var apply = MethodSpec.methodBuilder("apply")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(returnType)
            .addParameter(Classes.httpClientResponse, "response")
            .addException(IOException.class)
            .addStatement("var _code = response.code()");
        apply.beginControlFlow("switch (_code)");
        for (var response : operation.responses) {
            if (hasDynamicStatusCode(response)) {
                continue;
            }
            apply.beginControlFlow("case $L ->", response.code);
            addResponseMapping(ctx, apply, operation, response, returnType);
            apply.endControlFlow();
        }
        apply.beginControlFlow("default ->");
        var ranges = operation.responses.stream()
            .filter(io.koraframework.openapi.generator.AbstractGenerator::isRangeCode)
            .sorted(Comparator.comparingInt(r -> rangeCodeLowerBound(r.code)))
            .toList();
        for (var range : ranges) {
            apply.beginControlFlow("if (_code >= $L && _code < $L)", rangeCodeLowerBound(range.code), rangeCodeUpperBound(range.code));
            addResponseMapping(ctx, apply, operation, range, returnType);
            apply.endControlFlow();
        }
        var defaultResponse = operation.responses.stream().filter(response -> response.isDefault).findFirst();
        if (defaultResponse.isPresent()) {
            if (operation.responses.stream().noneMatch(io.koraframework.openapi.generator.AbstractGenerator::isSuccessCode)) {
                // without a declared 2xx, the `default` response is the successful one too
                apply.beginControlFlow("if (_code >= 200 && _code < 300)")
                    .addStatement("return this.$N.apply(response)", responseMapperFieldName(operation, defaultResponse.get()))
                    .endControlFlow();
            }
            addErrorResponseMapping(ctx, apply, operation, defaultResponse.get());
        } else {
            apply.addStatement("throw $T.fromResponse(response)", Classes.httpClientResponseException);
        }
        apply.endControlFlow();
        apply.endControlFlow();
        if (exceptionMode) {
            b.addType(bufferedResponseType())
                .addMethod(bufferedResponseMethod())
                .addMethod(responseExceptionMethod());
        }
        return b.addMethod(apply.build()).build();
    }

    private void addResponseMapping(OperationsMap ctx, MethodSpec.Builder apply, CodegenOperation operation, CodegenResponse response, TypeName returnType) {
        if (isSuccessCode(response)) {
            if (params.clientResponseMode != SUCCESSFUL) {
                apply.addStatement("return $T.left(this.$N.apply(response))", Classes.either, responseMapperFieldName(operation, response));
            } else if (returnType.equals(fullResponseType(ctx, operation)) || hasStreamingBody(response)) {
                apply.addStatement("return this.$N.apply(response)", responseMapperFieldName(operation, response));
            } else {
                apply.addStatement("return ($T) this.$N.apply(response)", returnType, responseMapperFieldName(operation, response));
            }
        } else {
            addErrorResponseMapping(ctx, apply, operation, response);
        }
    }

    private void addErrorResponseMapping(OperationsMap ctx, MethodSpec.Builder apply, CodegenOperation operation, CodegenResponse response) {
        if (params.clientResponseMode != SUCCESSFUL) {
            apply.addStatement("return $T.right(this.$N.apply(response))", Classes.either, responseMapperFieldName(operation, response));
            return;
        }
        var responseType = fullResponseType(ctx, operation);
        var exceptionType = ClassName.get(apiPackage, ctx.get("classname").toString(), ClientApiGenerator.responseExceptionSimpleName(ctx, response));
        apply.addStatement("var _bufferedResponse = bufferedResponse(response)")
            .addStatement("$T _response", responseType)
            .beginControlFlow("try")
            .addStatement("_response = this.$N.apply(_bufferedResponse.response())", responseMapperFieldName(operation, response))
            .nextControlFlow("catch ($T e)", Exception.class)
            .addStatement("throw responseException(response, _bufferedResponse.body(), e)")
            .endControlFlow();
        if (response.dataType != null) {
            apply.addStatement("throw new $T(response.code(), response.headers(), (($T) _response).content(), _bufferedResponse.body())", exceptionType, responseWithCodeType(ctx, operation, response));
        } else {
            apply.addStatement("throw new $T(response.code(), response.headers(), _bufferedResponse.body())", exceptionType);
        }
    }

    private TypeSpec bufferedResponseType() {
        var bodyType = ArrayTypeName.of(TypeName.BYTE);
        var constructor = MethodSpec.constructorBuilder()
            .addParameter(bodyType, "body")
            .addParameter(Classes.httpClientResponse, "response")
            .build();
        return TypeSpec.recordBuilder("BufferedResponse")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .recordConstructor(constructor)
            .build();
    }

    private MethodSpec bufferedResponseMethod() {
        return MethodSpec.methodBuilder("bufferedResponse")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(ClassName.bestGuess("BufferedResponse"))
            .addParameter(Classes.httpClientResponse, "response")
            .addException(IOException.class)
            .beginControlFlow("try (var body = response.body())")
            .addStatement("var contentType = body.contentType()")
            .addStatement("var full = body.getFullContentIfAvailable()")
            .beginControlFlow("if (full != null)")
            .addStatement("byte[] bytes")
            .beginControlFlow("if (full.hasArray() && full.arrayOffset() == 0 && full.array().length == full.remaining())")
            .addStatement("bytes = full.array()")
            .nextControlFlow("else")
            .addStatement("bytes = new byte[full.remaining()]")
            .addStatement("full.get(bytes)")
            .endControlFlow()
            .addStatement("return new BufferedResponse(bytes, new $T(response.code(), response.headers(), $T.of(contentType, bytes)))", Classes.simpleHttpClientResponse, Classes.httpBody)
            .endControlFlow()
            .beginControlFlow("try (var is = body.asInputStream())")
            .addStatement("var bytes = is.readAllBytes()")
            .addStatement("return new BufferedResponse(bytes, new $T(response.code(), response.headers(), $T.of(contentType, bytes)))", Classes.simpleHttpClientResponse, Classes.httpBody)
            .endControlFlow()
            .endControlFlow()
            .build();
    }

    private MethodSpec responseExceptionMethod() {
        return MethodSpec.methodBuilder("responseException")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(Classes.httpClientResponseException)
            .addParameter(Classes.httpClientResponse, "response")
            .addParameter(ArrayTypeName.of(TypeName.BYTE), "body")
            .addParameter(Exception.class, "cause")
            .addStatement("var exception = new $T(response.code(), response.headers(), body)", Classes.httpClientResponseException)
            .addStatement("exception.addSuppressed(cause)")
            .addStatement("return exception")
            .build();
    }

    private ClassName responseMapperClassName(ClassName mappers, CodegenOperation operation, CodegenResponse response) {
        return mappers.nestedClass(capitalize(operation.operationId) + response.code + "ApiResponseMapper");
    }

    private String responseMapperFieldName(CodegenOperation operation, CodegenResponse response) {
        return operation.operationId + capitalize(response.isDefault ? "Default" : response.code) + "ResponseMapper";
    }

    private boolean usesSuccessfulResponseMapper(OperationsMap ctx, CodegenOperation operation) {
        return params.clientResponseMode == SUCCESSFUL && (hasErrorResponses(operation)
            || rawResponseEntityType(operation) == null && !clientReturnType(ctx, operation).equals(fullResponseType(ctx, operation)));
    }

    private boolean hasErrorResponses(CodegenOperation operation) {
        return operation.responses.stream().anyMatch(response -> !isSuccessCode(response));
    }

    private TypeName clientReturnType(OperationsMap ctx, CodegenOperation operation) {
        var streamingType = streamingClientReturnType(operation, fullResponseType(ctx, operation));
        if (streamingType != null) {
            return streamingType;
        }
        var responseClassName = fullResponseType(ctx, operation);
        if (params.clientResponseMode != SUCCESSFUL) {
            return responseClassName;
        }
        var successfulResponses = operation.responses.stream()
            .filter(io.koraframework.openapi.generator.AbstractGenerator::isSuccessCode)
            .toList();
        if (successfulResponses.size() == 1) {
            var response = successfulResponses.getFirst();
            return operation.responses.size() == 1
                ? responseClassName
                : responseClassName.nestedClass(capitalize(operation.operationId) + response.code + "ApiResponse");
        }
        if (successfulResponses.size() > 1) {
            var dataType = successfulResponses.getFirst().dataType;
            if (dataType != null && successfulResponses.stream().allMatch(response -> dataType.equals(response.dataType))) {
                return responseClassName.nestedClass(responseClassName.simpleName().replaceAll("ApiResponse$", "") + sanitizeSharedResponseName(dataType) + "ApiResponse");
            }
        }
        return responseClassName;
    }

    private ClassName fullResponseType(OperationsMap ctx, CodegenOperation operation) {
        return ClassName.get(apiPackage, ctx.get("classname") + "Responses", capitalize(operation.operationId) + "ApiResponse");
    }

    private ClassName responseWithCodeType(OperationsMap ctx, CodegenOperation operation, CodegenResponse response) {
        var responseType = fullResponseType(ctx, operation);
        return operation.responses.size() == 1
            ? responseType
            : responseType.nestedClass(capitalize(operation.operationId) + (response.isDefault ? "Default" : response.code) + "ApiResponse");
    }

    private static String sanitizeSharedResponseName(String dataType) {
        var name = dataType.replaceAll("[^a-zA-Z0-9]", "");
        return name.isBlank() ? "Content" : capitalize(name);
    }
}
