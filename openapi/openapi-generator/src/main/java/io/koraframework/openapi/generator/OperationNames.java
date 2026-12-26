package io.koraframework.openapi.generator;

import io.koraframework.openapi.generator.common.CodegenMode;
import io.swagger.v3.oas.models.OpenAPI;
import org.apache.commons.lang3.StringUtils;
import org.openapitools.codegen.CodegenConfig;
import org.openapitools.codegen.utils.CamelizeOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.openapitools.codegen.utils.StringUtils.camelize;

final class OperationNames {

    private static final Logger logger = LoggerFactory.getLogger(KoraCodegen.class);
    /**
     * Public no-arg {@link Object} methods: a Java client method with such a name clashes with them in the no-arg per-method config accessor
     * (final method or incompatible return type). Protected {@code clone} and {@code finalize} can be overridden and are not renamed.
     */
    private static final Set<String> JAVA_OBJECT_METHOD_NAMES = Set.of("getClass", "hashCode", "toString", "notify", "notifyAll", "wait");
    // Client config accessors reserved by the HTTP client processors.
    private static final Set<String> CLIENT_CONFIG_METHOD_NAMES = Set.of("url", "telemetry", "requestTimeout");

    private final CodegenConfig codegen;
    private final CodegenMode mode;
    private final Map<String, String> clientOperationNames = new HashMap<>();

    OperationNames(CodegenConfig codegen, CodegenMode mode) {
        this.codegen = codegen;
        this.mode = mode;
    }

    String methodName(String operationId) {
        var assignedName = clientOperationNames.get(operationId);
        if (assignedName != null) {
            return assignedName;
        }
        var name = normalize(operationId);
        if (mode.isClient() && CLIENT_CONFIG_METHOD_NAMES.contains(name)) {
            return camelize("call_" + name, CamelizeOption.LOWERCASE_FIRST_CHAR);
        }
        return name;
    }

    void reserveClientNames(OpenAPI openAPI) {
        clientOperationNames.clear();
        if (!mode.isClient() || openAPI.getPaths() == null) {
            return;
        }
        var usedNames = new HashSet<String>();
        var conflictingNames = new LinkedHashMap<String, String>();
        for (var path : openAPI.getPaths().values()) {
            for (var operation : path.readOperations()) {
                var id = operation.getOperationId();
                if (StringUtils.isEmpty(id)) {
                    continue;
                }
                var name = normalize(id);
                if (CLIENT_CONFIG_METHOD_NAMES.contains(name)) {
                    conflictingNames.put(id, name);
                } else {
                    usedNames.add(name);
                }
            }
        }
        for (var entry : conflictingNames.entrySet()) {
            var base = camelize("call_" + entry.getValue(), CamelizeOption.LOWERCASE_FIRST_CHAR);
            var name = base;
            for (int suffix = 2; !usedNames.add(name); suffix++) {
                name = base + suffix;
            }
            clientOperationNames.put(entry.getKey(), name);
            logger.warn("{} (reserved client config name) cannot be used as method name. Renamed to {}", entry.getKey(), name);
        }
    }

    private String normalize(String operationId) {
        // throw exception if method name is empty
        if (StringUtils.isEmpty(operationId)) {
            throw new IllegalArgumentException("""
                Invalid OpenAPI operation: missing `operationId`.

                Kora uses `operationId` to generate method names, so every operation must define a non-empty value.

                Fix: add a unique `operationId` to this OpenAPI operation.
                """);
        }

        var sanitizedOperationId = codegen.sanitizeName(operationId);
        if (sanitizedOperationId.isEmpty()) {
            throw new IllegalArgumentException("""
                Invalid OpenAPI operation: `operationId` '%s' has no characters usable in a method name.

                Fix: use letters or digits in the `operationId` of this OpenAPI operation.
                """.formatted(operationId));
        }
        operationId = camelize(sanitizedOperationId, CamelizeOption.LOWERCASE_FIRST_CHAR);

        // method name cannot use reserved keyword, e.g. return
        if (codegen.reservedWords().contains(operationId.toLowerCase(Locale.ROOT)) || mode == CodegenMode.JAVA_CLIENT && JAVA_OBJECT_METHOD_NAMES.contains(operationId)) {
            String newOperationId = camelize("call_" + operationId, CamelizeOption.LOWERCASE_FIRST_CHAR);
            logger.warn("{} (reserved word) cannot be used as method name. Renamed to {}", operationId, newOperationId);
            return newOperationId;
        }

        // operationId starts with a number
        if (operationId.matches("^\\d.*")) {
            logger.warn(operationId + " (starting with a number) cannot be used as method name. Renamed to " + camelize("call_" + operationId), true);
            operationId = camelize("call_" + operationId, CamelizeOption.LOWERCASE_FIRST_CHAR);
        }

        return operationId;
    }
}
