package io.koraframework.openapi.generator.javagen;

import com.palantir.javapoet.*;
import io.koraframework.openapi.generator.CodegenParams;
import org.apache.commons.lang3.StringUtils;
import org.openapitools.codegen.CodegenOperation;
import org.openapitools.codegen.CodegenParameter;
import org.openapitools.codegen.CodegenResponse;
import org.openapitools.codegen.CodegenSecurity;
import org.openapitools.codegen.model.OperationsMap;

import javax.lang.model.element.Modifier;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

import static io.koraframework.openapi.generator.CodegenParams.ClientResponseMode.SUCCESSFUL;
import static io.koraframework.openapi.generator.SecurityData.hasNonAnonymousRequirements;

public class ClientApiGenerator extends AbstractJavaGenerator<OperationsMap> {

    @Override
    public JavaFile generate(OperationsMap ctx) {
        var b = TypeSpec.interfaceBuilder((String) ctx.get("classname"))
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(generated())
            .addAnnotation(buildHttpClientAnnotation(ctx));
        for (var operation : ctx.getOperations().getOperation()) {
            b.addMethod(buildMethod(ctx, operation));
            if (operation.getHasFormParams()) {
                b.addType(buildFormParamsRecord(ctx, operation));
            }
            var optionalParams = operation.optionalParams.stream()
                .filter(p -> !p.isPathParam)
                .filter(p -> !p.isFormParam)
                .filter(p -> !(p.isHeaderParam && operation.implicitHeadersParams.stream().anyMatch(h -> p.paramName.equals(h.paramName))))
                .toList();
            if (!optionalParams.isEmpty()) {
                writeJavaClientApiOptionalParams(ctx, operation, optionalParams);
                b.addMethod(buildRequiredArgsCall(ctx, operation, optionalParams));
                b.addMethod(buildRequiredArgsWithArgsCall(ctx, operation, optionalParams));
            }
        }
        for (var response : successfulResponseExceptionResponses(ctx)) {
            b.addType(buildResponseException(ctx, response));
        }

        return JavaFile.builder(apiPackage, b.build()).build();
    }

    private MethodSpec buildRequiredArgsCall(OperationsMap ctx, CodegenOperation operation, List<CodegenParameter> optionalParams) {
        var returnType = clientReturnType(ctx, operation);
        var b = MethodSpec.methodBuilder(operation.operationId)
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .returns(returnType)
            .addCode("return this.$N(", operation.operationId);
        if (operation.isDeprecated) {
            b.addAnnotation(Deprecated.class);
        }
        var paramsCounter = 0;
        if (operation.hasAuthMethods && params.authAsMethodArgument) {
            for (var param : this.buildAuthParameters(operation)) {
                b.addParameter(param);
                if (paramsCounter > 0) {
                    b.addCode(", ");
                }
                paramsCounter++;
                b.addCode("$N", param.name());
            }
        }
        if (hasRawBodyHeaders(operation)) {
            if (paramsCounter > 0) {
                b.addCode(", ");
            }
            b.addParameter(httpHeadersParameter());
            b.addCode("additionalHeaders");
            paramsCounter++;
        }

        for (int i = 0; i < operation.allParams.size(); i++) {
            var p = operation.allParams.get(i);
            if (p.isFormParam) {
                continue;
            }
            if (p.isHeaderParam && operation.implicitHeadersParams.stream().anyMatch(h -> p.paramName.equals(h.paramName))) {
                continue;
            }
            if (paramsCounter > 0) {
                b.addCode(", ");
            }
            if (p.isPathParam) {
                var type = asType(ctx, operation, p);
                b.addParameter(type, p.paramName);
                b.addCode(p.paramName);
                paramsCounter++;
                continue;
            }
            var type = asType(ctx, operation, p);
            if (p.required) {
                b.addParameter(type, p.paramName);
                b.addCode(p.paramName);
            } else {
                b.addCode("($T) null", type.box());
            }
            paramsCounter++;
        }
        if (operation.getHasFormParams()) {
            if (paramsCounter > 0) {
                b.addCode(", ");
            }
            b.addParameter(ClassName.get(apiPackage, (String) ctx.get("classname"), StringUtils.capitalize(operation.operationId) + "FormParam"), "form");
            b.addCode("form");
        }
        return b.addCode(");\n").build();
    }

    private MethodSpec buildRequiredArgsWithArgsCall(OperationsMap ctx, CodegenOperation operation, List<CodegenParameter> optionalParams) {
        var returnType = clientReturnType(ctx, operation);
        var b = MethodSpec.methodBuilder(operation.operationId)
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .returns(returnType)
            .addCode("return this.$N(", operation.operationId);
        if (operation.isDeprecated) {
            b.addAnnotation(Deprecated.class);
        }
        var paramsCounter = 0;
        if (operation.hasAuthMethods && params.authAsMethodArgument) {
            for (var param : this.buildAuthParameters(operation)) {
                b.addParameter(param);
                if (paramsCounter > 0) {
                    b.addCode(", ");
                }
                paramsCounter++;
                b.addCode("$N", param.name());
            }
        }
        if (hasRawBodyHeaders(operation)) {
            if (paramsCounter > 0) {
                b.addCode(", ");
            }
            b.addParameter(httpHeadersParameter());
            b.addCode("additionalHeaders");
            paramsCounter++;
        }
        for (int i = 0; i < operation.allParams.size(); i++) {
            var p = operation.allParams.get(i);
            if (p.isFormParam) {
                continue;
            }
            if (p.isHeaderParam && operation.implicitHeadersParams.stream().anyMatch(h -> p.paramName.equals(h.paramName))) {
                continue;
            }
            if (paramsCounter > 0) {
                b.addCode(", ");
            }
            if (p.isPathParam) {
                var type = asType(ctx, operation, p);
                b.addParameter(type, p.paramName);
                b.addCode(p.paramName);
                paramsCounter++;
                continue;
            }
            if (optionalParams.stream().anyMatch(o -> p.paramName.equals(o.paramName))) {
                b.addCode("optionalArguments.$N()", p.paramName);
            } else {
                var type = asType(ctx, operation, p);
                b.addParameter(type, p.paramName);
                b.addCode(p.paramName);
            }
            paramsCounter++;
        }
        if (operation.getHasFormParams()) {
            if (paramsCounter > 0) {
                b.addCode(", ");
            }
            b.addParameter(ClassName.get(apiPackage, (String) ctx.get("classname"), StringUtils.capitalize(operation.operationId) + "FormParam"), "form");
            b.addCode("form");
        }
        b.addParameter(optionalArgsClassName(ctx, operation), "optionalArguments");
        return b.addCode(");\n").build();
    }

    private void writeJavaClientApiOptionalParams(OperationsMap ctx, CodegenOperation operation, List<CodegenParameter> optionalParams) {
        try {
            JavaFile.builder(apiPackage, buildJavaClientApiOptionalParams(ctx, operation, optionalParams))
                .build()
                .writeTo(Path.of(outputFolder));
        } catch (IOException e) {
            throw new IllegalStateException("""
                Kora internal error: failed to write generated OpenAPI client optional parameters.

                Operation: `%s`
                Output folder: `%s`

                Please report this with the OpenAPI specification and generator output directory.
                """.formatted(operation.operationId, outputFolder), e);
        }
    }

    private TypeSpec buildJavaClientApiOptionalParams(OperationsMap ctx, CodegenOperation operation, List<CodegenParameter> optionalParams) {
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PRIVATE);
        if (operation.isDeprecated) {
            constructor.addAnnotation(Deprecated.class);
        }
        var recordClassName = optionalArgsClassName(ctx, operation);

        var typeSpec = TypeSpec.classBuilder(recordClassName.simpleName())
            .addAnnotation(generated())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL);

        var empty = MethodSpec.methodBuilder("empty")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(recordClassName)
            .addCode("return new $T(", recordClassName);
        for (int i = 0; i < optionalParams.size(); i++) {
            if (i > 0) {
                empty.addCode(", ");
            }
            empty.addCode("null");
        }
        empty.addCode(");\n");
        typeSpec.addMethod(empty.build());

        var defaults = MethodSpec.methodBuilder("defaults")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(recordClassName)
            .addCode("return new $T(", recordClassName);
        for (int i = 0; i < optionalParams.size(); i++) {
            if (i > 0) {
                defaults.addCode(", ");
            }
            var p = optionalParams.get(i);
            if (p.defaultValue != null) {
                defaults.addCode("$L", p.defaultValue);
            } else if (p.enumDefaultValue != null) {
                defaults.addCode("$L", p.enumDefaultValue);
            } else {
                defaults.addCode("null");
            }
        }
        defaults.addCode(");\n");
        typeSpec.addMethod(defaults.build());

        var accessors = new java.util.ArrayList<MethodSpec>();
        for (var optionalParam : optionalParams) {
            var type = asType(ctx, operation, optionalParam).box().annotated(AnnotationSpec.builder(Classes.nullable).build());
            constructor.addParameter(ParameterSpec.builder(type, optionalParam.paramName).build());
            constructor.addStatement("this.$N = $N", optionalParam.paramName, optionalParam.paramName);
            typeSpec.addField(FieldSpec.builder(type, optionalParam.paramName, Modifier.PRIVATE).build());
            accessors.add(MethodSpec.methodBuilder(optionalParam.paramName)
                .addModifiers(Modifier.PUBLIC)
                .returns(type)
                .addStatement("return this.$N", optionalParam.paramName)
                .build());
        }
        typeSpec.addMethod(constructor.build());
        accessors.forEach(typeSpec::addMethod);

        for (var optionalParam : optionalParams) {
            var type = asType(ctx, operation, optionalParam).box();
            var wither = MethodSpec.methodBuilder("with" + StringUtils.capitalize(optionalParam.paramName))
                .returns(recordClassName)
                .addModifiers(Modifier.PUBLIC)
                .addParameter(type, optionalParam.paramName)
                .addStatement("this.$N = $N", optionalParam.paramName, optionalParam.paramName)
                .addStatement("return this");
            typeSpec.addMethod(wither.build());
        }

        return typeSpec.build();
    }

    private ClassName optionalArgsClassName(OperationsMap ctx, CodegenOperation operation) {
        return ClassName.get(apiPackage, ctx.get("classname").toString() + StringUtils.capitalize(operation.operationId) + "OptArgs");
    }


    private MethodSpec buildMethod(OperationsMap ctx, CodegenOperation operation) {
        var b = MethodSpec.methodBuilder(operation.operationId)
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .addJavadoc(buildMethodJavadoc(ctx, operation));
        if (operation.isDeprecated) {
            b.addAnnotation(Deprecated.class);
        }
        this.buildAdditionalMethodAnnotations(ctx, operation).forEach(b::addAnnotation);
        this.buildImplicitHeaders(operation).forEach(b::addAnnotation);
        b.addAnnotation(this.buildHttpRoute(operation));
        var clientMapping = clientMapping(ctx, operation);
        if (clientMapping != null) {
            b.addAnnotation(AnnotationSpec.builder(Classes.mapping)
                .addMember("value", "$T.class", ClassName.bestGuess(clientMapping.type()))
                .build());
        } else if (usesStreamingOperationMapper(operation) || usesSuccessfulResponseMapper(ctx, operation)) {
            var suffix = params.clientResponseMode == SUCCESSFUL ? "SuccessfulResponseMapper" : "StreamingResponseMapper";
            b.addAnnotation(AnnotationSpec.builder(Classes.mapping)
                .addMember("value", "$T.class", ClassName.get(apiPackage, ctx.get("classname") + "ClientResponseMappers", StringUtils.capitalize(operation.operationId) + suffix))
                .build());
        } else {
            var op = StringUtils.capitalize(operation.operationId);
            var mappersClass = ctx.get("classname") + "ClientResponseMappers";
            for (var response : operation.responses) {
                // Exact codes are registered directly. Ranges (4XX, 5XX, ...) and the OpenAPI `default`
                // response cannot be an int `code`, so they are funneled through a single aggregate
                // DEFAULT mapper registered below.
                if (hasDynamicStatusCode(response)) {
                    continue;
                }
                b.addAnnotation(AnnotationSpec.builder(Classes.responseCodeMapper)
                    .addMember("code", "$L", response.code)
                    .addMember("mapper", "$T.class", ClassName.get(apiPackage, mappersClass, op + response.code + "ApiResponseMapper"))
                    .build()
                );
            }
            var hasRanges = operation.responses.stream().anyMatch(io.koraframework.openapi.generator.AbstractGenerator::isRangeCode);
            var defaultResponse = operation.responses.stream().filter(r -> r.isDefault).findFirst().orElse(null);
            if (hasRanges) {
                b.addAnnotation(AnnotationSpec.builder(Classes.responseCodeMapper)
                    .addMember("code", "$T.DEFAULT", Classes.responseCodeMapper)
                    .addMember("mapper", "$T.class", ClassName.get(apiPackage, mappersClass, op + "DefaultCodeApiResponseMapper"))
                    .build()
                );
            } else if (defaultResponse != null) {
                b.addAnnotation(AnnotationSpec.builder(Classes.responseCodeMapper)
                    .addMember("code", "$T.DEFAULT", Classes.responseCodeMapper)
                    .addMember("mapper", "$T.class", ClassName.get(apiPackage, mappersClass, op + defaultResponse.code + "ApiResponseMapper"))
                    .build()
                );
            }
        }
        if (!params.authAsMethodArgument) {
            var requirement = this.security.securityRequirementByOperation.get(operation.operationId);
            if (hasNonAnonymousRequirements(requirement)) {
                var interceptorTag = this.security.interceptorTagBySecurityRequirement.get(requirement);
                var annotation = AnnotationSpec.builder(Classes.interceptWith)
                    .addMember("value", "$T.class", Classes.httpClientInterceptor)
                    .addMember("tag", "$T.class", ClassName.get(apiPackage, "ApiSecurity", interceptorTag))
                    .build();
                b.addAnnotation(annotation);
            }
        }

        this.buildInterceptors(ctx, operation, Classes.httpClientInterceptor).forEach(b::addAnnotation);
        b.returns(clientReturnType(ctx, operation));
        if (operation.hasAuthMethods && params.authAsMethodArgument) {
            for (var param : this.buildAuthParameters(operation)) {
                b.addParameter(param);
            }
        }
        if (hasRawBodyHeaders(operation)) {
            b.addParameter(httpHeadersParameter());
        }
        for (var param : operation.allParams) {
            if (param.isFormParam) {
                continue; // form params are handled separately
            }
            if (param.isHeaderParam && operation.implicitHeadersParams != null && operation.implicitHeadersParams.stream().anyMatch(h -> h.paramName.equals(param.paramName))) {
                continue;
            }
            b.addParameter(this.buildParameter(ctx, operation, param));
        }
        if (operation.getHasFormParams()) {
            var className = ClassName.get(
                apiPackage, (String) ctx.get("classname"), StringUtils.capitalize(operation.operationId) + "FormParam"
            );
            var mapper = ClassName.get(
                apiPackage, ctx.get("classname") + "ClientRequestMappers", StringUtils.capitalize(operation.operationId) + "FormParamRequestMapper"
            );
            var parameter = ParameterSpec.builder(className, "form")
                .addAnnotation(AnnotationSpec.builder(Classes.mapping)
                    .addMember("value", "$T.class", mapper)
                    .build()
                )
                .build();
            b.addParameter(parameter);
        }
        return b.build();
    }

    private CodegenParams.ClientMapping clientMapping(OperationsMap ctx, CodegenOperation operation) {
        CodegenParams.ClientMapping result = null;
        for (var extension : resolveExtensions(ctx, operation)) {
            if (extension.clientMapping() != null) {
                result = extension.clientMapping();
            }
        }
        return result;
    }

    private ParameterSpec httpHeadersParameter() {
        return ParameterSpec.builder(Classes.httpHeaders, "additionalHeaders")
            .addAnnotation(AnnotationSpec.builder(Classes.header).build())
            .build();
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
                : responseClassName.nestedClass(StringUtils.capitalize(operation.operationId) + response.code + "ApiResponse");
        }
        if (successfulResponses.size() > 1) {
            var dataType = successfulResponses.getFirst().dataType;
            if (dataType != null && successfulResponses.stream().allMatch(response -> dataType.equals(response.dataType))) {
                return responseClassName.nestedClass(responseClassName.simpleName().replaceAll("ApiResponse$", "") + sanitizeSharedResponseName(dataType) + "ApiResponse");
            }
        }
        return responseClassName;
    }

    private boolean usesSuccessfulResponseMapper(OperationsMap ctx, CodegenOperation operation) {
        return params.clientResponseMode == SUCCESSFUL && (hasErrorResponses(operation)
            || rawResponseEntityType(operation) == null && !clientReturnType(ctx, operation).equals(fullResponseType(ctx, operation)));
    }

    private boolean hasErrorResponses(CodegenOperation operation) {
        return operation.responses.stream().anyMatch(response -> !isSuccessCode(response));
    }

    private ClassName fullResponseType(OperationsMap ctx, CodegenOperation operation) {
        return ClassName.get(apiPackage, ctx.get("classname") + "Responses", StringUtils.capitalize(operation.operationId) + "ApiResponse");
    }

    private List<CodegenResponse> successfulResponseExceptionResponses(OperationsMap ctx) {
        var responses = new LinkedHashMap<String, CodegenResponse>();
        for (var operation : ctx.getOperations().getOperation()) {
            if (!usesSuccessfulResponseMapper(ctx, operation)) {
                continue;
            }
            for (var response : operation.responses) {
                if (isErrorResponse(response)) {
                    responses.putIfAbsent(response.dataType == null ? "" : response.dataType, response);
                }
            }
        }
        return List.copyOf(responses.values());
    }

    private boolean isErrorResponse(CodegenResponse response) {
        return !isSuccessCode(response);
    }

    private TypeSpec buildResponseException(OperationsMap ctx, CodegenResponse response) {
        var bodyType = ArrayTypeName.of(TypeName.BYTE);
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(TypeName.INT, "code")
            .addParameter(Classes.httpHeaders, "headers");
        var b = TypeSpec.classBuilder(responseExceptionSimpleName(ctx, response))
            .addAnnotation(generated())
            .addAnnotation(AnnotationSpec.builder(SuppressWarnings.class).addMember("value", "$S", "serial").build())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .superclass(Classes.httpClientResponseException);
        if (response.dataType != null) {
            var contentType = asType(response);
            constructor.addParameter(contentType, "content");
            b.addField(contentType, "content", Modifier.PRIVATE, Modifier.FINAL);
        }
        constructor.addParameter(bodyType, "body")
            .addStatement("super(code, headers, body)");
        if (response.dataType != null) {
            constructor.addStatement("this.content = content");
            b.addMethod(MethodSpec.methodBuilder("getContent")
                .addModifiers(Modifier.PUBLIC)
                .returns(asType(response))
                .addStatement("return this.content")
                .build());
        }
        return b.addMethod(constructor.build()).build();
    }

    static String responseExceptionSimpleName(OperationsMap ctx, CodegenResponse response) {
        return ctx.get("classname") + (response.dataType == null ? "NoContent" : sanitizeSharedResponseName(response.dataType)) + "HttpClientResponseException";
    }

    private static String sanitizeSharedResponseName(String dataType) {
        var name = dataType.replaceAll("[^a-zA-Z0-9]", "");
        return name.isBlank() ? "Content" : StringUtils.capitalize(name);
    }

    protected List<ParameterSpec> buildAuthParameters(CodegenOperation op) {
        return op.authMethods.stream()
            .filter(a -> params.primaryAuth == null || a.name.equals(params.primaryAuth))
            .map(authMethod -> buildAuthParameter(authMethod, op))
            .toList();
    }

    protected ParameterSpec buildAuthParameter(CodegenSecurity authMethod, CodegenOperation op) {
        var authName = getAuthName(securitySchemeVarName(authMethod.name), op.allParams);
        var p = ParameterSpec.builder(ClassName.get(String.class).annotated(AnnotationSpec.builder(Classes.nullable).build()), authName);
        if (authMethod.isKeyInQuery) {
            return p.addAnnotation(AnnotationSpec.builder(Classes.query)
                    .addMember("value", "$S", authMethod.keyParamName)
                    .build()
                )
                .build();
        }
        if (authMethod.isKeyInHeader) {
            return p.addAnnotation(AnnotationSpec.builder(Classes.header)
                    .addMember("value", "$S", authMethod.keyParamName)
                    .build()
                )
                .build();
        }
        if (authMethod.isKeyInCookie) {
            return p.addAnnotation(AnnotationSpec.builder(Classes.cookie)
                    .addMember("value", "$S", authMethod.keyParamName)
                    .build()
                )
                .build();
        }
        if (authMethod.isOAuth || authMethod.isOpenId || authMethod.isBasicBearer || authMethod.isBasic || authMethod.isBasicBasic) {
            for (var parameter : op.headerParams) {
                if ("Authorization".equalsIgnoreCase(parameter.paramName)) {
                    throw new IllegalArgumentException(authorizationParameterConflictError(op));
                }
            }
            return p.addAnnotation(AnnotationSpec.builder(Classes.header)
                    .addMember("value", "$S", "authorization")
                    .build()
                )
                .build();
        }

        throw new IllegalStateException(unsupportedAuthArgumentLocationError(authMethod, op));
    }

    private static String authorizationParameterConflictError(CodegenOperation operation) {
        return """
            Invalid OpenAPI operation `%s`: authorization parameter conflict.

            `authAsMethodArgument` needs to generate an `Authorization` header argument for the selected security scheme,
            but the operation already declares a header parameter named `Authorization`.

            Fix: remove or rename the explicit `Authorization` header parameter, or disable `authAsMethodArgument`.
            """.formatted(operation.operationId);
    }

    private static String unsupportedAuthArgumentLocationError(CodegenSecurity authMethod, CodegenOperation operation) {
        return """
            Invalid OpenAPI security argument for operation `%s`.

            Security scheme `%s` cannot be mapped to a generated method argument.
            Supported locations: query, header, cookie, or `Authorization` header for http/oauth/openId schemes.

            Fix: use a supported security scheme location, select another `primaryAuth`, or disable `authAsMethodArgument`.
            """.formatted(operation.operationId, authMethod.name);
    }

    private static String getAuthName(String name, List<CodegenParameter> parameters) {
        for (var parameter : parameters) {
            if (name.equals(parameter.paramName)) {
                return getAuthName("_" + name, parameters);
            }
        }

        return name;
    }


    private AnnotationSpec buildHttpClientAnnotation(OperationsMap ctx) {
        var httpClientAnnotation = AnnotationSpec.builder(Classes.httpClient);
        if (params.clientConfig != null || params.clientConfigPrefix != null) {
            var configPath = params.clientConfigPrefix != null
                ? params.clientConfigPrefix + "." + StringUtils.uncapitalize(ctx.get("classname").toString())
                : params.clientConfig;
            httpClientAnnotation.addMember("value", "$S", configPath);
        }
        var tag = ctx.get("baseName").toString();
        var clientTag = params.clientTags.get(tag);
        var defaultTag = params.clientTags.get("*");
        if (clientTag != null && clientTag.httpClientTag() != null) {
            httpClientAnnotation.addMember("httpClientTag", clientTag.httpClientTag() + ".class");
        } else if (defaultTag != null && defaultTag.httpClientTag() != null) {
            httpClientAnnotation.addMember("httpClientTag", defaultTag.httpClientTag() + ".class");
        }
        if (clientTag != null && clientTag.telemetryTag() != null) {
            httpClientAnnotation.addMember("telemetryTag", clientTag.telemetryTag() + ".class");
        } else if (defaultTag != null && defaultTag.telemetryTag() != null) {
            httpClientAnnotation.addMember("telemetryTag", defaultTag.telemetryTag() + ".class");
        }
        return httpClientAnnotation.build();
    }
}
