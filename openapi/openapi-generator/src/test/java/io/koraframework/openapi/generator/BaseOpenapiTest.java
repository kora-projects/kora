package io.koraframework.openapi.generator;

import org.junit.jupiter.api.io.TempDir;
import org.openapitools.codegen.DefaultGenerator;
import org.openapitools.codegen.config.CodegenConfigurator;

import javax.annotation.Nullable;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public abstract class BaseOpenapiTest {
    @TempDir
    protected Path openapiSourcesDir;

    public record SwaggerParams(String spec, String name, Options options) {
        public static final class Options {
            public boolean authAsArg;
            public boolean includeServerRequest;
            public boolean implicitHeaders;
            @Nullable
            public String implicitHeadersRegex;
            public boolean defaultDelegate;
            @Nullable
            public String rawBodyMode;
            @Nullable
            public String clientConfig = "test";
            @Nullable
            public String clientConfigPrefix;
            @Nullable
            public String securityConfigPrefix;
            public boolean useSecurityDeclarationOrder;
            @Nullable
            public String clientResponseMode;
            public Map<String, String> typeMappings = Map.of();
            public String tags = """
                {
                    "*": {
                      "httpClientTag": "java.lang.String",
                      "telemetryTag": "java.lang.String"
                    }
                  }
                """;
            @Nullable
            public String prefixPath;
            public boolean urlEncodedFormObjectsAsJson;

            public Options setAuthAsArg(boolean authAsArg) {
                this.authAsArg = authAsArg;
                return this;
            }

            public Options setIncludeServerRequest(boolean includeServerRequest) {
                this.includeServerRequest = includeServerRequest;
                return this;
            }

            public Options setImplicitHeaders(boolean implicitHeaders) {
                this.implicitHeaders = implicitHeaders;
                return this;
            }

            public Options setImplicitHeadersRegex(@Nullable String implicitHeadersRegex) {
                this.implicitHeadersRegex = implicitHeadersRegex;
                return this;
            }

            public Options setDefaultDelegate(boolean defaultDelegate) {
                this.defaultDelegate = defaultDelegate;
                return this;
            }

            public Options setRawBodyMode(@Nullable String rawBodyMode) {
                this.rawBodyMode = rawBodyMode;
                return this;
            }

            public Options setClientConfig(@Nullable String clientConfig) {
                this.clientConfig = clientConfig;
                return this;
            }

            public Options setClientConfigPrefix(@Nullable String clientConfigPrefix) {
                this.clientConfigPrefix = clientConfigPrefix;
                return this;
            }

            public Options setSecurityConfigPrefix(@Nullable String securityConfigPrefix) {
                this.securityConfigPrefix = securityConfigPrefix;
                return this;
            }

            public Options setUseSecurityDeclarationOrder(boolean useSecurityDeclarationOrder) {
                this.useSecurityDeclarationOrder = useSecurityDeclarationOrder;
                return this;
            }

            public Options setClientResponseMode(@Nullable String clientResponseMode) {
                this.clientResponseMode = clientResponseMode;
                return this;
            }

            public Options setPrefixPath(@Nullable String prefixPath) {
                this.prefixPath = prefixPath;
                return this;
            }

            public Options setUrlEncodedFormObjectsAsJson(boolean urlEncodedFormObjectsAsJson) {
                this.urlEncodedFormObjectsAsJson = urlEncodedFormObjectsAsJson;
                return this;
            }

            public Options setTypeMappings(Map<String, String> typeMappings) {
                this.typeMappings = typeMappings;
                return this;
            }

            public Options setTags(String tags) {
                this.tags = tags;
                return this;
            }

            @Override
            public String toString() {
                return "Options{" +
                       "authAsArg=" + authAsArg +
                       ", includeServerRequest=" + includeServerRequest +
                       ", implicitHeaders=" + implicitHeaders +
                       ", implicitHeadersRegex=" + implicitHeadersRegex +
                       ", defaultDelegate=" + defaultDelegate +
                       ", rawBodyMode='" + rawBodyMode + '\'' +
                       ", clientConfig='" + clientConfig + '\'' +
                       ", clientConfigPrefix='" + clientConfigPrefix + '\'' +
                       ", securityConfigPrefix='" + securityConfigPrefix + '\'' +
                       ", useSecurityDeclarationOrder=" + useSecurityDeclarationOrder +
                       ", clientResponseMode='" + clientResponseMode + '\'' +
                       '}';
            }
        }
    }


    public static SwaggerParams[] generateParams() {
        var result = new ArrayList<SwaggerParams>();

        var files = new String[]{
            "/example/petstoreV2.yaml",
            "/example/petstoreV3.yaml",
            "/example/petstoreV3_additional_props.yaml",
            "/example/petstoreV3_discriminator.yaml",
            "/example/petstoreV3_discriminator_inline_enum.yaml",
            "/example/petstoreV3_discriminator_no_mapping.yaml",
            "/example/petstoreV3_discriminator_names_mapped.yaml",
            "/example/petstoreV3_discriminator_reserved.yaml",
            "/example/petstoreV3_enum.yaml",
            "/example/petstoreV3_enum_names.yaml",
            "/example/petstoreV3_filter.yaml",
            "/example/petstoreV3_form.yaml",
            "/example/petstoreV3_format_symbols.yaml",
            "/example/petstoreV3_nullable.yaml",
            "/example/petstoreV3_request_parameters.yaml",
            "/example/petstoreV3_security_all.yaml",
            "/example/petstoreV3_security_api_key.yaml",
            "/example/petstoreV3_security_basic.yaml",
            "/example/petstoreV3_security_bearer.yaml",
            "/example/petstoreV3_security_cookie.yaml",
            "/example/petstoreV3_security_cookie_and.yaml",
            "/example/petstoreV3_security_oauth.yaml",
            "/example/petstoreV3_security_multi.yaml",
            "/example/petstoreV3_security_anonymous.yaml",
            "/example/petstoreV3_security_order.yaml",
            "/example/petstoreV3_single_response.yaml",
            "/example/petstoreV3_same_response_model.yaml",
            "/example/petstoreV3_bare_object.yaml",
            "/example/petstoreV3_map_response.yaml",
            "/example/petstoreV3_client_successful_response.yaml",
            "/example/petstoreV3_responses.yaml",
            "/example/petstoreV3_response_ranges.yaml",
            "/example/petstoreV3_response_ranges_no_default.yaml",
            "/example/petstoreV3_requests.yaml",
            "/example/petstoreV3_scalar_bodies.yaml",
            "/example/petstoreV3_types.yaml",
            "/example/petstoreV3_validation.yaml",
            "/example/petstoreV3_enum_sign_collision.yaml",
            "/example/petstoreV3_operation_notify.yaml",
            "/example/petstoreV3_client_config_operation_names.yaml",
            "/example/petstoreV3_webhooks31.yaml",
            "/example/petstoreV3_anytype_allof_map.yaml",
            "/example/petstoreV3_model_enums_defaults.yaml",
            "/example/petstoreV3_json_media_types.yaml",
            "/example/petstoreV3_property_names.yaml",
            "/example/petstoreV3_operation_names.yaml",
            "/example/petstoreV3_defaults.yaml",
            "/example/petstoreV3_map_of_arrays_response.yaml",
            "/example/petstoreV3_allof_required.yaml",
            "/example/petstoreV3_anyof_discriminator.yaml",
            "/example/petstoreV3_anyof_plain.yaml",
        };

        for (var fileName : files) {
            var name = fileName.substring(fileName.lastIndexOf('/') + 1)
                .replace(".yaml", "")
                .replace(".json", "");

            result.add(new SwaggerParams(fileName, name, new SwaggerParams.Options()));

            if (fileName.contains("security")) {
                result.add(new SwaggerParams(fileName, name + "_auth_arg", new SwaggerParams.Options().setAuthAsArg(true)));
            }

            if (name.equals("petstoreV2") || name.equals("petstoreV3")) {
                result.add(new SwaggerParams(fileName, name + "_server_request", new SwaggerParams.Options().setIncludeServerRequest(true)));
                result.add(new SwaggerParams(fileName, name + "_implicit_headers", new SwaggerParams.Options().setImplicitHeaders(true)));
                result.add(new SwaggerParams(fileName, name + "_implicit_headers_regex", new SwaggerParams.Options().setImplicitHeadersRegex("first.*")));
            }

            if (name.equals("petstoreV3")) {
                result.add(new SwaggerParams(fileName, name + "_default_delegate", new SwaggerParams.Options().setDefaultDelegate(true)));
            }
            if (name.equals("petstoreV3_client_successful_response")) {
                result.add(new SwaggerParams(fileName, name + "_successful", new SwaggerParams.Options().setClientResponseMode("SUCCESSFUL")));
            }
        }

        return result.toArray(SwaggerParams[]::new);
    }

    /**
     * {@link #generateParams()} without the variants that differ only by options a client generator does not read.
     */
    public static SwaggerParams[] generateClientParams() {
        return Arrays.stream(generateParams())
            .filter(p -> !p.options().includeServerRequest && !p.options().defaultDelegate)
            .toArray(SwaggerParams[]::new);
    }

    /**
     * {@link #generateParams()} without the variants that differ only by options a server generator does not read.
     */
    public static SwaggerParams[] generateServerParams() {
        return Arrays.stream(generateParams())
            .filter(p -> !p.options().authAsArg && p.options().clientResponseMode == null)
            .toArray(SwaggerParams[]::new);
    }

    protected static long countJavadocReturnTags(String content) {
        return content.lines()
            .filter(line -> line.contains("* @return "))
            .count();
    }

    protected static boolean containsMultilineStoreInventoryReturn(String content) {
        var lines = content.lines().toList();
        for (int i = 0; i < lines.size() - 3; i++) {
            if (lines.get(i).contains("@return Stored payload (status code 200)")
                && lines.get(i + 1).contains("Validation error (status code 400)")
                && lines.get(i + 2).contains("Validation error (status code 404)")
                && lines.get(i + 3).contains("Unknown server error (status code 500)")) {
                return !lines.get(i).contains(" or ")
                       && !lines.get(i + 1).contains("@return")
                       && !lines.get(i + 2).contains("@return")
                       && !lines.get(i + 3).contains("@return");
            }
        }
        return false;
    }

    protected static String readFile(List<File> files, String fileName) throws Exception {
        return Files.readString(files.stream()
            .map(File::toPath)
            .filter(path -> path.getFileName().toString().equals(fileName))
            .findFirst()
            .orElseThrow(() -> new AssertionError(fileName + " was not generated")));
    }

    protected final List<File> generate(String name, String mode, String spec, SwaggerParams.Options options) throws Exception {
        return generate(openapiSourcesDir, name, mode, spec, options);
    }

    protected static List<File> generate(Path outputDir, String name, String mode, String spec, SwaggerParams.Options options) throws Exception {
        var dir = outputDir.toAbsolutePath().toString();
        var packageName = "io.koraframework.openapi.generator." + name.replace('-', '_') + "." + mode.replace('-', '_');

        var configurator = new CodegenConfigurator()
            .setGeneratorName("kora")
            .setInputSpec(spec) // or from the server
            .setOutputDir(dir)
            .setApiPackage(packageName + ".api")
            .setModelPackage(packageName + ".model")
            .setGlobalProperties(Map.of(
                "skipFormModel", "false"
            ))
            .addAdditionalProperty("mode", mode)
            .addAdditionalProperty("extensions", """
                {
                  "*": {
                    "additionalModelTypeAnnotations": [
                      "@io.koraframework.json.common.annotation.JsonInclude(io.koraframework.json.common.annotation.JsonInclude.IncludeType.ALWAYS)"
                    ],
                    "interceptorTag": "java.lang.String"
                  }
                }
                """)
            .addAdditionalProperty("tags", options.tags)
            .addAdditionalProperty("enableServerValidation", name.contains("validation"))
            .addAdditionalProperty("authAsMethodArgument", options.authAsArg)
            .addAdditionalProperty("implicitHeaders", options.implicitHeaders)
            .addAdditionalProperty("useSecurityDeclarationOrder", options.useSecurityDeclarationOrder)
            .addAdditionalProperty("requestInDelegateParams", options.includeServerRequest)
            .addAdditionalProperty("requestInDelegateParams", options.includeServerRequest);

        if (options.clientConfig != null) {
            configurator.addAdditionalProperty("clientConfig", options.clientConfig);
        }
        if (options.clientConfigPrefix != null) {
            configurator.addAdditionalProperty("clientConfigPrefix", options.clientConfigPrefix);
        }
        if (options.securityConfigPrefix != null) {
            configurator.addAdditionalProperty("securityConfigPrefix", options.securityConfigPrefix);
        }
        if (options.rawBodyMode != null) {
            configurator.addAdditionalProperty("rawBodyMode", options.rawBodyMode);
        }
        if (options.clientResponseMode != null) {
            configurator.addAdditionalProperty("clientResponseMode", options.clientResponseMode);
        }
        if (options.prefixPath != null) {
            configurator.addAdditionalProperty("prefixPath", options.prefixPath);
        }
        if (options.urlEncodedFormObjectsAsJson) {
            configurator.addAdditionalProperty("urlEncodedFormObjectsAsJson", true);
        }

        options.typeMappings.forEach(configurator::addTypeMapping);

        if (options.defaultDelegate) {
            configurator.addAdditionalProperty("delegateMethodBodyMode", "throwException");
        }

        if (options.implicitHeadersRegex != null) {
            configurator.addAdditionalProperty("implicitHeadersRegex", options.implicitHeadersRegex);
        }

        if (spec.contains("_filter")) {
            configurator.addOpenapiNormalizer("FILTER", "operationId:updatePets|getDeliveries|getSystems");
            configurator.addAdditionalProperty("filterWithModels", "true");
        }

        var clientOptInput = configurator.toClientOptInput();
        var generator = new DefaultGenerator();
        var generatedFiles = new ArrayList<>(generator.opts(clientOptInput).generate());
        var generatedPaths = new HashSet<>(generatedFiles.stream().map(file -> file.toPath().toAbsolutePath()).toList());
        try (var files = Files.walk(outputDir)) {
            files.filter(Files::isRegularFile)
                .map(Path::toAbsolutePath)
                .filter(path -> !generatedPaths.contains(path))
                .map(Path::toFile)
                .forEach(generatedFiles::add);
        }
        return generatedFiles;
    }
}
