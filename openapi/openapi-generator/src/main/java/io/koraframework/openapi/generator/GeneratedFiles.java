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
        var extension = "." + extension();
        codegen.modelTemplateFiles().put(language() + "Model.mustache", extension);
        codegen.apiTemplateFiles().put(language() + side() + "Api.mustache", (params.codegenMode.isServer() ? "Controller" : "") + extension);
        codegen.apiTemplateFiles().put(language() + "ApiResponses.mustache", "Responses" + extension);
        codegen.apiTemplateFiles().put(language() + side() + "ResponseMappers.mustache", side() + "ResponseMappers" + extension);
        if (params.codegenMode.isServer()) {
            codegen.apiTemplateFiles().put(language() + "ServerApiDelegate.mustache", "Delegate" + extension);
            if (params.delegateMethodBodyMode != DelegateMethodBodyMode.NONE) {
                codegen.apiTemplateFiles().put(language() + "ServerApiModule.mustache", "Module" + extension);
            }
        }
    }

    void useRequestMappers(boolean hasRequestMappers) {
        var requestMappersTemplate = language() + side() + "RequestMappers.mustache";
        if (hasRequestMappers) {
            codegen.apiTemplateFiles().put(requestMappersTemplate, side() + "RequestMappers." + extension());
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
            var securitySchemaClass = codegen.apiFileFolder() + File.separator + "ApiSecurity." + extension();
            codegen.supportingFiles().add(new SupportingFile(language() + side() + "SecuritySchema.mustache", securitySchemaClass));
        }
    }

    private String language() {
        return params.codegenMode.isJava() ? "java" : "kotlin";
    }

    private String side() {
        return params.codegenMode.isClient() ? "Client" : "Server";
    }

    private String extension() {
        return params.codegenMode.isJava() ? "java" : "kt";
    }
}
