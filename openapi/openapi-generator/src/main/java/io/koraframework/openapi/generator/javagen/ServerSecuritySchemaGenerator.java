package io.koraframework.openapi.generator.javagen;

import com.palantir.javapoet.*;
import io.koraframework.openapi.generator.common.Classes;
import org.openapitools.codegen.CodegenSecurity;

import javax.lang.model.element.Modifier;
import java.util.*;

import static io.koraframework.openapi.generator.common.SecurityData.hasAnonymousRequirement;

public class ServerSecuritySchemaGenerator extends AbstractJavaGenerator<Map<String, Object>> {

    @Override
    public JavaFile generate(Map<String, Object> ctx) {
        var b = TypeSpec.interfaceBuilder("ApiSecurity")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(generated())
            .addAnnotation(Classes.module);
        var tags = new HashSet<String>();
        @SuppressWarnings("unchecked")
        var authMethods = (List<CodegenSecurity>) ctx.get("authMethods");

        tags.addAll(security.interceptorTagBySecurityRequirement.values());
        tags.addAll(security.principalExtractorTagBySecurityRequirementNames.values());

        for (var tag : tags) {
            b.addType(buildTag(tag));
        }
        for (var entry : security.principalExtractorTagBySecurityRequirementNames.entrySet()) {
            var securityRequirementNames = entry.getKey();
            var tag = entry.getValue();
            if (securityRequirementNames.size() > 1) {
                b.addType(buildAuthData(tag, securityRequirementNames, authMethods));
            }
        }

        for (var entry : security.interceptorTagBySecurityRequirement.entrySet()) {
            var requirement = entry.getKey();
            var tag = entry.getValue();
            b.addType(buildAuthGroupInterceptor(tag, new ArrayList<>(requirement), authMethods));
            b.addMethod(buildAuthGroupInterceptorComponent(tag, new ArrayList<>(requirement), authMethods));
        }

        return JavaFile.builder(apiPackage, b.build()).build();
    }

    private TypeSpec buildAuthData(String tag, Set<String> securityRequirementNames, List<CodegenSecurity> authMethods) {
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        for (var securityRequirementName : securityRequirementNames) {
            var authMethod = authMethods.stream().filter(m -> m.name.equals(securityRequirementName)).findFirst().get();
            var javadoc = authMethodParameterJavadoc(authMethod);
            constructor.addParameter(ParameterSpec.builder(String.class, securitySchemeVarName(securityRequirementName))
                .addJavadoc("$L", javadoc)
                .build()
            );
        }
        return TypeSpec.recordBuilder(tag + "AuthData")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .recordConstructor(constructor.build())
            .build();
    }

    private static String authMethodParameterJavadoc(CodegenSecurity authMethod) {
        if (authMethod.isOAuth || authMethod.isOpenId || authMethod.isBasic || authMethod.isBasicBasic || authMethod.isBasicBearer) {
            return "'Authorization' header of request\n";
        }
        if (authMethod.isApiKey) {
            if (authMethod.isKeyInHeader) {
                return "'" + authMethod.keyParamName + "' header of request\n";
            } else if (authMethod.isKeyInQuery) {
                return "'" + authMethod.keyParamName + "' query parameter value\n";
            } else if (authMethod.isKeyInCookie) {
                return "'" + authMethod.keyParamName + "' cookie value\n";
            } else {
                throw new IllegalArgumentException(invalidApiKeyLocationError(authMethod));
            }

        }
        return "\n";
    }

    private MethodSpec buildAuthGroupInterceptorComponent(String interceptorTag, List<Map<String, Set<String>>> security, List<CodegenSecurity> authMethods) {
        var interceptorClass = ClassName.get(apiPackage, "ApiSecurity", interceptorTag + "HttpServerInterceptor");
        var b = MethodSpec.methodBuilder(interceptorTag + "HttpServerInterceptor")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .addAnnotation(securityTagAnnotation(interceptorTag))
            .addAnnotation(Classes.defaultComponent)
            .returns(interceptorClass)
            .addCode("return new $T(", interceptorClass);
        var seen = new HashSet<String>();
        for (var securityRequirement : security) {
            if (securityRequirement.isEmpty()) {
                continue;
            }
            var principalExtractorTag = this.security.principalExtractorTagBySecurityRequirementNames.get(securityRequirement.keySet());
            if (!seen.add(principalExtractorTag)) {
                continue;
            }
            var param = securityRequirementPrincipalExtractorParameter(authMethods, securityRequirement, principalExtractorTag);
            b.addParameter(param);
            if (seen.size() > 1) {
                b.addCode(", ");
            }
            b.addCode("$N", param.name());
        }
        b.addCode(");\n");

        return b.build();
    }

    private ParameterSpec securityRequirementPrincipalExtractorParameter(List<CodegenSecurity> authMethods, Map<String, Set<String>> securityRequirement, String principalExtractorTag) {
        var needScopes = authMethods.stream()
            .filter(auth -> securityRequirement.containsKey(auth.name))
            .anyMatch(auth -> auth.isOAuth || auth.isOpenId);
        var extractorType = ParameterizedTypeName.get(
            Classes.httpServerPrincipalExtractor,
            securityRequirement.size() == 1 ? ClassName.get(String.class) : ClassName.get(apiPackage, "ApiSecurity", principalExtractorTag + "AuthData"),
            needScopes ? Classes.principalWithScopes : Classes.principal
        );
        return ParameterSpec.builder(extractorType, principalExtractorTag + "_")
            .addAnnotation(securityTagAnnotation(principalExtractorTag))
            .build();
    }

    private TypeSpec buildAuthGroupInterceptor(String interceptorTag, List<Map<String, Set<String>>> security, List<CodegenSecurity> authMethods) {
        var b = TypeSpec.classBuilder(interceptorTag + "HttpServerInterceptor")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addAnnotation(generated())
            .addSuperinterface(Classes.httpServerInterceptor);
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        var seen = new HashSet<String>();
        for (var securityRequirement : security) {
            if (securityRequirement.isEmpty()) {
                continue;
            }
            var principalExtractorTag = this.security.principalExtractorTagBySecurityRequirementNames.get(securityRequirement.keySet());
            if (!seen.add(principalExtractorTag)) {
                continue;
            }
            var param = securityRequirementPrincipalExtractorParameter(authMethods, securityRequirement, principalExtractorTag);
            constructor.addParameter(param);
            constructor.addStatement("this.$N = $N", param.name(), param.name());
            b.addField(param.type(), param.name());
        }
        b.addMethod(constructor.build());
        var intercept = MethodSpec.methodBuilder("intercept")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(Classes.httpServerResponse)
            .addParameter(Classes.httpServerRequest, "request")
            .addParameter(Classes.httpServerInterceptChain, "chain")
            .addException(Exception.class);

        var securitySchemaSeen = new HashSet<String>();
        var securityRequirementSeen = new HashSet<String>();
        var allowAnonymous = hasAnonymousRequirement(security);
        var hasScopeRequirement = security.stream().anyMatch(requirement -> requirement.entrySet().stream().anyMatch(e -> !e.getValue().isEmpty()
            && authMethods.stream().anyMatch(s -> s.name.equals(e.getKey()) && (Boolean.TRUE.equals(s.isOAuth) || Boolean.TRUE.equals(s.isOpenId)))));
        if (hasScopeRequirement && !allowAnonymous) {
            intercept.addStatement("var forbidden = false");
        }
        for (var securityRequirement : security) {
            if (securityRequirement.isEmpty()) {
                continue;
            }
            for (var entry : securityRequirement.entrySet()) {
                var securitySchemaName = entry.getKey();
                var scopes = entry.getValue();
                if (securitySchemaSeen.add(securitySchemaName)) {
                    var securitySchema = authMethods.stream().filter(s -> s.name.equals(securitySchemaName)).findFirst().get();
                    if (securitySchema.isApiKey) {
                        if (securitySchema.isKeyInHeader) {
                            intercept.addStatement("var $N = request.headers().getFirst($S)", securityCredentialVariableName(securitySchema), securitySchema.keyParamName);
                        } else if (securitySchema.isKeyInQuery) {
                            var queryVariableName = securityCredentialVariableName(securitySchema);
                            intercept.addStatement("var $N = request.queryParams().get($S)", queryVariableName + "List", securitySchema.keyParamName);
                            intercept.addStatement("var $N = $N == null || $N.isEmpty() ? null : $N.iterator().next()", queryVariableName, queryVariableName + "List", queryVariableName + "List", queryVariableName + "List");
                        } else if (securitySchema.isKeyInCookie) {
                            intercept.addStatement("var $N = request.cookies().stream().filter(c -> $S.equals(c.name())).map(c -> c.value()).findFirst().orElse(null)", securityCredentialVariableName(securitySchema), securitySchema.keyParamName);
                        } else {
                            throw new IllegalArgumentException(invalidApiKeyLocationError(securitySchema));
                        }
                    } else if (securitySchema.isBasicBasic || securitySchema.isBasicBearer || securitySchema.isOAuth || securitySchema.isOpenId) {
                        intercept.addStatement("var $N = request.headers().getFirst($S)", securityCredentialVariableName(securitySchema), "authorization");
                    } else {
                        throw new IllegalArgumentException(unsupportedSecurityTypeError(securitySchema));
                    }
                }
            }
            var extractorTag = this.security.principalExtractorTagBySecurityRequirementNames.get(securityRequirement.keySet());
            if (securityRequirementSeen.add(extractorTag)) {
                if (securityRequirement.size() == 1) {
                    var securitySchemaName = securityRequirement.keySet().stream().findFirst().get();
                    var securitySchema = authMethods.stream().filter(s -> s.name.equals(securitySchemaName)).findFirst().get();
                    intercept.addStatement("var $N = this.$N_.extract(request, $N)", extractorTag, extractorTag, securityCredentialVariableName(securitySchema));
                } else {
                    var authData = ClassName.get(this.apiPackage, "ApiSecurity", extractorTag + "AuthData");

                    var params = securityRequirement.keySet()
                        .stream()
                        .map(name -> authMethods.stream()
                            .filter(method -> method.name.equals(name))
                            .findFirst()
                            .map(method -> CodeBlock.of("$N", securityCredentialVariableName(method)))
                            .orElseThrow())
                        .collect(CodeBlock.joining(", ", "(", ")"));
                    intercept.addStatement("var $N = this.$N_.extract(\n  request,\n  new $T$L)", extractorTag, extractorTag, authData, params);
                }
            }
            intercept.beginControlFlow("if ($N != null)", extractorTag);
            var scopesCount = 0;
            for (var entry : securityRequirement.entrySet()) {
                var securitySchemaName = entry.getKey();
                var scopes = entry.getValue();
                var securitySchema = authMethods.stream().filter(s -> s.name.equals(securitySchemaName)).findFirst().get();
                if ((Boolean.TRUE.equals(securitySchema.isOAuth) || Boolean.TRUE.equals(securitySchema.isOpenId)) && !scopes.isEmpty()) {
                    for (var scope : scopes) {
                        intercept.beginControlFlow("if ($N.scopes().contains($S))", extractorTag, scope);
                        scopesCount++;
                    }
                }
            }
            intercept.addStatement("return $T.with($N, () -> chain.process(request))", Classes.principal, extractorTag);
            for (var i = 0; i < scopesCount; i++) {
                intercept.endControlFlow();
            }
            if (scopesCount > 0 && !allowAnonymous) {
                intercept.addStatement("forbidden = true");
            }

            intercept.endControlFlow();

            intercept.addCode("\n");
        }
        if (allowAnonymous) {
            intercept.addStatement("return chain.process(request)");
        } else {
            if (hasScopeRequirement) {
                intercept.beginControlFlow("if (forbidden)");
                intercept.addStatement("throw $T.of(403, $S)", Classes.httpServerResponseException, "Forbidden");
                intercept.endControlFlow();
            }
            intercept.addStatement("throw $T.of(401, $S)", Classes.httpServerResponseException, "Unauthorized");
        }
        b.addMethod(intercept.build());
        return b.build();
    }

    private String securityCredentialVariableName(CodegenSecurity securitySchema) {
        var name = securitySchemeVarName(securitySchema.name);
        if (securitySchema.isApiKey) {
            if (securitySchema.isKeyInHeader) {
                return name + "Header";
            }
            if (securitySchema.isKeyInQuery) {
                return name + "Query";
            }
            if (securitySchema.isKeyInCookie) {
                return name + "Cookie";
            }
        }
        return securitySchema.isBasicBasic || securitySchema.isBasicBearer || securitySchema.isOAuth || securitySchema.isOpenId
            ? name + "Header"
            : name;
    }

    private static String invalidApiKeyLocationError(CodegenSecurity securitySchema) {
        return """
            Invalid OpenAPI apiKey security scheme `%s`.

            Kora server security supports apiKey extraction from header, query, or cookie.
            Unsupported location metadata: scheme=`%s`, keyParamName=`%s`

            Fix: set a valid `in` value for this apiKey security scheme.
            """.formatted(securitySchema.name, securitySchema.scheme, securitySchema.keyParamName);
    }

    private static String unsupportedSecurityTypeError(CodegenSecurity securitySchema) {
        return """
            Unsupported OpenAPI server security scheme `%s`.

            Scheme type: `%s`

            Supported server security types: apiKey, http basic/bearer, and oauth2/openId authorization headers.
            Fix: use a supported security scheme or handle this scheme manually outside generated interceptors.
            """.formatted(securitySchema.name, securitySchema.type);
    }

    private TypeSpec buildTag(String name) {
        return TypeSpec.classBuilder(name)
            .addAnnotation(generated())
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .build();
    }
}
