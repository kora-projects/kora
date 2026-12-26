package io.koraframework.openapi.generator;

import io.koraframework.openapi.generator.common.CodegenParams;
import io.koraframework.openapi.generator.common.DelegateMethodBodyMode;
import io.koraframework.openapi.generator.javagen.FormPartsModuleGenerator;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.jspecify.annotations.Nullable;
import org.openapitools.codegen.CodegenConfig;
import org.openapitools.codegen.SupportingFile;

import java.io.File;
import java.util.Map;
import java.util.Objects;

final class GeneratedFiles {

    private final CodegenConfig codegen;
    private final CodegenParams params;

    GeneratedFiles(CodegenConfig codegen, CodegenParams params) {
        this.codegen = codegen;
        this.params = params;
    }

    void addTemplates() {
        switch (params.codegenMode) {
            case JAVA_CLIENT -> {
                codegen.modelTemplateFiles().put("javaModel.mustache", ".java");
                codegen.apiTemplateFiles().put("javaClientApi.mustache", ".java");
                codegen.apiTemplateFiles().put("javaApiResponses.mustache", "Responses.java");
                codegen.apiTemplateFiles().put("javaClientResponseMappers.mustache", "ClientResponseMappers.java");
            }
            case JAVA_SERVER -> {
                codegen.apiTemplateFiles().put("javaServerApi.mustache", "Controller.java");
                codegen.apiTemplateFiles().put("javaServerApiDelegate.mustache", "Delegate.java");
                codegen.apiTemplateFiles().put("javaApiResponses.mustache", "Responses.java");
                codegen.apiTemplateFiles().put("javaServerResponseMappers.mustache", "ServerResponseMappers.java");
                codegen.modelTemplateFiles().put("javaModel.mustache", ".java");

                if (params.delegateMethodBodyMode != DelegateMethodBodyMode.NONE) {
                    codegen.apiTemplateFiles().put("javaServerApiModule.mustache", "Module.java");
                }
            }
            case KOTLIN_CLIENT -> {
                codegen.modelTemplateFiles().put("kotlinModel.mustache", ".kt");
                codegen.apiTemplateFiles().put("kotlinClientApi.mustache", ".kt");
                codegen.apiTemplateFiles().put("kotlinApiResponses.mustache", "Responses.kt");
                codegen.apiTemplateFiles().put("kotlinClientResponseMappers.mustache", "ClientResponseMappers.kt");
            }
            case KOTLIN_SERVER -> {
                codegen.modelTemplateFiles().put("kotlinModel.mustache", ".kt");
                codegen.apiTemplateFiles().put("kotlinServerApi.mustache", "Controller.kt");
                codegen.apiTemplateFiles().put("kotlinServerApiDelegate.mustache", "Delegate.kt");
                codegen.apiTemplateFiles().put("kotlinApiResponses.mustache", "Responses.kt");
                codegen.apiTemplateFiles().put("kotlinServerResponseMappers.mustache", "ServerResponseMappers.kt");

                if (params.delegateMethodBodyMode != DelegateMethodBodyMode.NONE) {
                    codegen.apiTemplateFiles().put("kotlinServerApiModule.mustache", "Module.kt");
                }
            }
        }
    }

    void useRequestMappers(boolean hasRequestMappers) {
        var side = params.codegenMode.isClient() ? "Client" : "Server";
        var requestMappersTemplate = language() + side + "RequestMappers.mustache";
        if (hasRequestMappers) {
            codegen.apiTemplateFiles().put(requestMappersTemplate, side + "RequestMappers." + extension());
        } else {
            codegen.apiTemplateFiles().remove(requestMappersTemplate);
        }
    }

    void addFormPartsModule() {
        // supporting files are rendered after all api files
        codegen.supportingFiles().add(new SupportingFile(language() + "FormPartsModule.mustache", codegen.apiFileFolder() + File.separator + FormPartsModuleGenerator.CLASS_NAME + "." + extension()));
    }

    void addSupportingFiles(@Nullable Map<String, SecurityScheme> securitySchemas) {
        if (params.codegenMode.isJava()) {
            var modelPackage = codegen.modelFileFolder() + File.separator + "package-info.java";
            codegen.supportingFiles().add(new SupportingFile("modelPackage.mustache", modelPackage));
            var apiPackage = codegen.apiFileFolder() + File.separator + "package-info.java";
            codegen.supportingFiles().add(new SupportingFile("apiPackage.mustache", apiPackage));
        }
        if (!Objects.requireNonNullElse(securitySchemas, Map.of()).isEmpty() && (params.codegenMode.isServer() || params.codegenMode.isClient() && !params.authAsMethodArgument)) {
            switch (params.codegenMode) {
                case JAVA_CLIENT -> {
                    var securitySchemaClass = codegen.apiFileFolder() + File.separator + "ApiSecurity.java";
                    codegen.supportingFiles().add(new SupportingFile("javaClientSecuritySchema.mustache", securitySchemaClass));
                }
                case JAVA_SERVER -> {
                    var securitySchemaClass = codegen.apiFileFolder() + File.separator + "ApiSecurity.java";
                    codegen.supportingFiles().add(new SupportingFile("javaServerSecuritySchema.mustache", securitySchemaClass));
                }
                case KOTLIN_CLIENT -> {
                    var securitySchemaClass = codegen.apiFileFolder() + File.separator + "ApiSecurity.kt";
                    codegen.supportingFiles().add(new SupportingFile("kotlinClientSecuritySchema.mustache", securitySchemaClass));
                }
                case KOTLIN_SERVER -> {
                    var securitySchemaClass = codegen.apiFileFolder() + File.separator + "ApiSecurity.kt";
                    codegen.supportingFiles().add(new SupportingFile("kotlinServerSecuritySchema.mustache", securitySchemaClass));
                }
            }
        }
    }

    private String language() {
        return params.codegenMode.isJava() ? "java" : "kotlin";
    }

    private String extension() {
        return params.codegenMode.isJava() ? "java" : "kt";
    }
}
