package io.koraframework.openapi.generator.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.type.TypeFactory;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.openapitools.codegen.CliOption;
import org.openapitools.codegen.utils.CamelizeOption;

import java.util.*;
import java.util.regex.Pattern;

import static org.openapitools.codegen.utils.StringUtils.camelize;

public class CodegenParams {
    public static final String CODEGEN_MODE = "mode";
    public static final String ENABLE_VALIDATION = "enableServerValidation";
    public static final String ENABLE_VALIDATION_INTERCEPTOR = "enableServerValidationInterceptor";
    public static final String URL_ENCODED_FORM_OBJECTS_AS_JSON = "urlEncodedFormObjectsAsJson";
    public static final String DISCRIMINATOR_CASE_SENSITIVE = "discriminatorCaseSensitive";
    public static final String PRIMARY_AUTH = "primaryAuth";
    public static final String CLIENT_CONFIG = "clientConfig";
    public static final String CLIENT_CONFIG_PREFIX = "clientConfigPrefix";
    public static final String SECURITY_CONFIG_PREFIX = "securityConfigPrefix";
    public static final String CLIENT_TAGS = "tags";
    public static final String REQUEST_DELEGATE_PARAMS = "requestInDelegateParams";
    public static final String EXTENSIONS = "extensions";
    public static final String SERVER_CONFIG_PREFIX = "serverConfigPrefix";
    public static final String AUTH_AS_METHOD_ARGUMENT = "authAsMethodArgument";
    public static final String FILTER_WITH_MODELS = "filterWithModels";
    public static final String PREFIX_PATH = "prefixPath";
    public static final String DELEGATE_METHOD_BODY_MODE = "delegateMethodBodyMode";
    public static final String IMPLICIT_HEADERS = "implicitHeaders";
    public static final String IMPLICIT_HEADERS_REGEX = "implicitHeadersRegex";
    public static final String FORCE_INCLUDE_OPTIONAL = "forceIncludeOptional";
    public static final String RAW_BODY_MODE = "rawBodyMode";
    public static final String USE_SECURITY_DECLARATION_ORDER = "useSecurityDeclarationOrder";
    public static final String CLIENT_RESPONSE_MODE = "clientResponseMode";

    public record TagClient(@Nullable String httpClientTag, @Nullable String telemetryTag) {}

    /**
     * Warnings already reported during this generation, so the same one is not repeated by every generator
     */
    public final Set<String> reportedWarnings = new HashSet<>();

    public CodegenMode codegenMode = CodegenMode.JAVA_CLIENT;
    public boolean enableValidation = false;
    public boolean enableValidationInterceptor = false;
    public boolean urlEncodedFormObjectsAsJson = false;
    public boolean authAsMethodArgument = false;
    public @Nullable String primaryAuth = null;
    public @Nullable String clientConfig = null;
    public @Nullable String clientConfigPrefix = null;
    public String securityConfigPrefix = null;
    public Map<String, TagClient> clientTags = new HashMap<>();
    public GeneratorExtensions extensions = new GeneratorExtensions(null, new HashMap<>(), new HashMap<>());
    public boolean requestInDelegateParams = false;
    public boolean filterWithModels = false;
    public @Nullable String prefixPath = "";
    public String serverConfigPrefix = "httpServer.controller.%{ControllerTypeNameInCamelCase}";
    public DelegateMethodBodyMode delegateMethodBodyMode = DelegateMethodBodyMode.NONE;
    public boolean implicitHeaders = false;
    public @Nullable Pattern implicitHeadersRegex = null;
    public boolean forceIncludeOptional = false;
    public RawBodyMode rawBodyMode = RawBodyMode.BYTES;
    public boolean useSecurityDeclarationOrder = false;
    public ClientResponseMode clientResponseMode = ClientResponseMode.SEALED;

    public static List<CliOption> cliOptions() {
        var cliOptions = new ArrayList<CliOption>();
        cliOptions.add(CliOption.newString(CODEGEN_MODE, "Generation mode (one of java, reactive or kotlin)"));
        cliOptions.add(CliOption.newString(SECURITY_CONFIG_PREFIX, "Config prefix for security config parsers"));
        cliOptions.add(CliOption.newString(PRIMARY_AUTH, "Specify primary HTTP client securityScheme if multiple are available for method"));
        cliOptions.add(CliOption.newString(CLIENT_CONFIG, "Generated client config path"));
        cliOptions.add(CliOption.newString(CLIENT_CONFIG_PREFIX, "Generated client config prefix for per-client config paths"));
        cliOptions.add(CliOption.newString(CLIENT_TAGS, "Json containing http client tags configuration for apis"));
        cliOptions.add(CliOption.newString(EXTENSIONS, "Json containing generator extensions for annotations and interceptors"));
        cliOptions.add(CliOption.newString(SERVER_CONFIG_PREFIX, "Generated server controller config prefix for extension annotation substitution"));
        cliOptions.add(CliOption.newBoolean(ENABLE_VALIDATION, "Generate validation related annotation on models and controllers"));
        cliOptions.add(CliOption.newBoolean(ENABLE_VALIDATION_INTERCEPTOR, "Generate `@InterceptWith(ValidationHttpServerInterceptor.class)` on controllers when validation is enabled, disabled by default"));
        cliOptions.add(CliOption.newBoolean(URL_ENCODED_FORM_OBJECTS_AS_JSON, "Send and read an object field of an `application/x-www-form-urlencoded` body without `encoding.contentType` as JSON in a single field, instead of the OpenAPI `form` style that makes a separate field of each property"));
        cliOptions.add(CliOption.newBoolean(REQUEST_DELEGATE_PARAMS, "Generate HttpServerRequest parameter in delegate methods"));
        cliOptions.add(CliOption.newBoolean(AUTH_AS_METHOD_ARGUMENT, "HTTP client authorization as method argument"));
        cliOptions.add(CliOption.newBoolean(FILTER_WITH_MODELS, "If enabled then when openapiNormalizer FILTER option is specified, will try to filter not only operations, but all unused models as well"));
        cliOptions.add(CliOption.newString(PREFIX_PATH, "Path prefix for HTTP Server controllers"));
        cliOptions.add(CliOption.newString(DELEGATE_METHOD_BODY_MODE, "Delegate method generation mode"));
        cliOptions.add(CliOption.newString(FORCE_INCLUDE_OPTIONAL, "If enabled forces Nullable and NonRequired fields to be included ALWAYS even if null, can't be enabled with enableJsonNullable simultaneously"));
        cliOptions.add(CliOption.newString(RAW_BODY_MODE, "Bare object request and response body mode (one of BYTES, BODY, OBJECT)"));
        cliOptions.add(CliOption.newBoolean(USE_SECURITY_DECLARATION_ORDER, "Use OpenAPI security requirement declaration order when generating auth tags and interceptors"));
        cliOptions.add(CliOption.newString(CLIENT_RESPONSE_MODE, "HTTP client response generation mode (one of SEALED, SUCCESSFUL)"));
        return cliOptions;
    }

    public static CodegenParams parse(Map<String, Object> additionalProperties) {
        var params = new CodegenParams();
        if (additionalProperties.containsKey(CODEGEN_MODE)) {
            params.codegenMode = CodegenMode.ofMode(additionalProperties.get(CODEGEN_MODE).toString());
        }
        if (additionalProperties.containsKey(CLIENT_TAGS)) {
            var clientTagsJson = additionalProperties.get(CLIENT_TAGS).toString();
            try {
                params.clientTags = new ObjectMapper().readerFor(TypeFactory.defaultInstance().constructMapType(Map.class, String.class, TagClient.class)).readValue(clientTagsJson);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException(invalidJsonOptionError(CLIENT_TAGS, clientTagsJson, "object keyed by OpenAPI tag name"), e);
            }
        }
        if (additionalProperties.containsKey(EXTENSIONS)) {
            params.extensions = parseExtensions(additionalProperties.get(EXTENSIONS).toString());
        }
        if (additionalProperties.containsKey(PRIMARY_AUTH)) {
            params.primaryAuth = additionalProperties.get(PRIMARY_AUTH).toString();
        }
        if (additionalProperties.containsKey(AUTH_AS_METHOD_ARGUMENT)) {
            params.authAsMethodArgument = Boolean.parseBoolean(additionalProperties.get(AUTH_AS_METHOD_ARGUMENT).toString());
        }
        if (additionalProperties.containsKey(CLIENT_CONFIG)) {
            params.clientConfig = additionalProperties.get(CLIENT_CONFIG).toString();
        }
        if (additionalProperties.containsKey(CLIENT_CONFIG_PREFIX)) {
            params.clientConfigPrefix = additionalProperties.get(CLIENT_CONFIG_PREFIX).toString();
        }
        if (additionalProperties.containsKey(SECURITY_CONFIG_PREFIX)) {
            params.securityConfigPrefix = additionalProperties.get(SECURITY_CONFIG_PREFIX).toString();
        }
        if (additionalProperties.containsKey(ENABLE_VALIDATION) && params.codegenMode.isServer()) {
            params.enableValidation = Boolean.parseBoolean(additionalProperties.get(ENABLE_VALIDATION).toString());
        }
        if (additionalProperties.containsKey(URL_ENCODED_FORM_OBJECTS_AS_JSON)) {
            params.urlEncodedFormObjectsAsJson = Boolean.parseBoolean(additionalProperties.get(URL_ENCODED_FORM_OBJECTS_AS_JSON).toString());
        }
        if (additionalProperties.containsKey(ENABLE_VALIDATION_INTERCEPTOR) && params.codegenMode.isServer()) {
            params.enableValidationInterceptor = Boolean.parseBoolean(additionalProperties.get(ENABLE_VALIDATION_INTERCEPTOR).toString());
        }
        if (additionalProperties.containsKey(REQUEST_DELEGATE_PARAMS) && params.codegenMode.isServer()) {
            params.requestInDelegateParams = Boolean.parseBoolean(additionalProperties.get(REQUEST_DELEGATE_PARAMS).toString());
        }
        if (additionalProperties.containsKey(FILTER_WITH_MODELS)) {
            params.filterWithModels = Boolean.parseBoolean(additionalProperties.get(FILTER_WITH_MODELS).toString());
        }
        if (additionalProperties.containsKey(PREFIX_PATH)) {
            params.prefixPath = additionalProperties.get(PREFIX_PATH).toString();
        }
        if (additionalProperties.containsKey(SERVER_CONFIG_PREFIX)) {
            params.serverConfigPrefix = additionalProperties.get(SERVER_CONFIG_PREFIX).toString();
        }
        if (additionalProperties.containsKey(DELEGATE_METHOD_BODY_MODE)) {
            params.delegateMethodBodyMode = DelegateMethodBodyMode.of(additionalProperties.get(DELEGATE_METHOD_BODY_MODE).toString());
        }
        if (additionalProperties.containsKey(IMPLICIT_HEADERS)) {
            params.implicitHeaders = Boolean.parseBoolean(additionalProperties.get(IMPLICIT_HEADERS).toString());
        }
        if (additionalProperties.containsKey(IMPLICIT_HEADERS_REGEX)) {
            params.implicitHeadersRegex = Optional.ofNullable(additionalProperties.get(IMPLICIT_HEADERS_REGEX).toString())
                .filter(s -> !s.isBlank())
                .map(s -> Pattern.compile(((String) s)))
                .orElse(null);
        }
        if (additionalProperties.containsKey(FORCE_INCLUDE_OPTIONAL)) {
            params.forceIncludeOptional = Boolean.parseBoolean(additionalProperties.get(FORCE_INCLUDE_OPTIONAL).toString());
        }
        if (additionalProperties.containsKey(RAW_BODY_MODE)) {
            params.rawBodyMode = RawBodyMode.of(additionalProperties.get(RAW_BODY_MODE).toString());
        }
        if (additionalProperties.containsKey(USE_SECURITY_DECLARATION_ORDER)) {
            params.useSecurityDeclarationOrder = Boolean.parseBoolean(additionalProperties.get(USE_SECURITY_DECLARATION_ORDER).toString());
        }
        if (additionalProperties.containsKey(CLIENT_RESPONSE_MODE)) {
            params.clientResponseMode = ClientResponseMode.of(additionalProperties.get(CLIENT_RESPONSE_MODE).toString());
        }
        return params;
    }

    public void validateClientConfig(@Nullable String inputSpec) {
        if (!codegenMode.isClient() || clientConfig != null && !clientConfig.isBlank() || clientConfigPrefix != null && !clientConfigPrefix.isBlank()) {
            return;
        }

        var fileName = Optional.ofNullable(inputSpec)
            .map(FilenameUtils::getBaseName)
            .filter(s -> !s.isBlank())
            .orElse("openapi");
        var suggestedName = camelize(fileName, CamelizeOption.LOWERCASE_FIRST_CHAR);
        throw new IllegalArgumentException(
            """
                Missing OpenAPI generator `clientConfig`.

                Generation mode `%s` creates an HTTP client and requires a config path for generated client settings.

                Fix: set `clientConfig`, for example: `httpClient.%s`.
                Alternatively set `clientConfigPrefix` when generating multiple tagged clients.
                """.formatted(codegenMode.getMode(), suggestedName)
        );
    }

    public @Nullable String clientConfigPath(String clientName) {
        if (clientConfigPrefix != null && !clientConfigPrefix.isBlank()) {
            return clientConfigPrefix + "." + StringUtils.uncapitalize(clientName);
        }
        return clientConfig;
    }

    private static GeneratorExtensions parseExtensions(String json) {
        var objectMapper = new ObjectMapper();
        try {
            var root = objectMapper.readTree(json);
            return new GeneratorExtensions(
                parseExtension(root.get("*")),
                parseExtensionMap(root.get("tags")),
                parseExtensionMap(root.get("operations"))
            );
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(invalidJsonOptionError(EXTENSIONS, json, "object with optional `*`, `tags`, and `operations` sections"), e);
        }
    }

    private static Map<String, GeneratorExtension> parseExtensionMap(@Nullable JsonNode node) {
        if (node == null || node.isNull()) {
            return new HashMap<>();
        }
        var result = new HashMap<String, GeneratorExtension>();
        node.fields().forEachRemaining(entry -> result.put(entry.getKey(), parseExtension(entry.getValue())));
        return result;
    }

    private static @Nullable GeneratorExtension parseExtension(@Nullable JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return new GeneratorExtension(
            parseStringList(node.get("additionalMethodAnnotations")),
            parseStringList(node.get("additionalTypeAnnotations")),
            parseStringList(node.get("additionalModelTypeAnnotations")),
            parseStringList(node.get("additionalEnumTypeAnnotations")),
            text(node.get("interceptorType")),
            parseStringList(node.get("interceptorTag")),
            parseClientMapping(node.get("clientMapping"))
        );
    }

    private static @Nullable ClientMapping parseClientMapping(@Nullable JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        var type = text(node.get("type"));
        if (type == null || type.isBlank()) {
            return null;
        }
        return new ClientMapping(type);
    }

    private static @Nullable String text(@Nullable JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    private static List<String> parseStringList(@Nullable JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (node.isArray()) {
            var result = new ArrayList<String>();
            node.forEach(value -> result.add(value.asText()));
            return result;
        }
        return List.of(node.asText());
    }

    public record GeneratorExtensions(@Nullable GeneratorExtension global,
                                      Map<String, GeneratorExtension> tags,
                                      Map<String, GeneratorExtension> operations) {}

    public record GeneratorExtension(List<String> additionalMethodAnnotations,
                                     List<String> additionalTypeAnnotations,
                                     List<String> additionalModelTypeAnnotations,
                                     List<String> additionalEnumTypeAnnotations,
                                     @Nullable String interceptorType,
                                     List<String> interceptorTag,
                                     @Nullable ClientMapping clientMapping) {}

    public record ClientMapping(String type) {}

    public enum RawBodyMode {
        BYTES,
        BODY,
        OBJECT;

        public static RawBodyMode of(String value) {
            try {
                return RawBodyMode.valueOf(value.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("""
                    Invalid OpenAPI generator `rawBodyMode`: `%s`.

                    Supported modes: %s

                    Fix: set generator option `rawBodyMode` to one of the supported values.
                    """.formatted(value, Arrays.toString(RawBodyMode.values())), e);
            }
        }
    }

    private static String invalidJsonOptionError(String optionName, String value, String expectedShape) {
        return """
            Invalid OpenAPI generator option `%s`.

            Expected JSON shape: %s
            Provided value: %s

            Fix: pass valid JSON for `%s`, or remove the option to use defaults.
            """.formatted(optionName, expectedShape, value, optionName);
    }

    public enum ClientResponseMode {
        SEALED,
        SUCCESSFUL;

        public static ClientResponseMode of(String value) {
            return ClientResponseMode.valueOf(value.toUpperCase(Locale.ROOT));
        }
    }
}
