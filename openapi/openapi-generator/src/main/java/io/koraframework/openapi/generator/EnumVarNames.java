package io.koraframework.openapi.generator;

import org.openapitools.codegen.model.EnumVarMap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

final class EnumVarNames {

    private final Map<String, String> symbolNames;

    EnumVarNames(Map<String, String> symbolNames) {
        this.symbolNames = symbolNames;
    }

    void assign(List<EnumVarMap> enumVars, List<String> rawNames, String dataType) {
        for (var rawName : rawNames) {
            var name = name(rawName, dataType);
            var deprecatedName = deprecatedName(rawName, dataType);
            if (!deprecatedName.equals(name)) {
                enumVars.stream()
                    .filter(e -> name.equals(e.get("name")))
                    .findFirst()
                    .ifPresent(enumVar -> enumVar.put("nameDeprecated", deprecatedName));
            }
        }

        // values that differ only in dropped characters, like `Etc/GMT+1` and `Etc/GMT-1`, get the same name:
        // `+` is spelled out as `PLUS` in such names, so they stay readable and do not depend on the order of values
        var names = rawNames.stream().map(n -> name(n, dataType)).toList();
        for (int i = 0; i < names.size() && i < enumVars.size(); i++) {
            var name = names.get(i);
            if (Collections.frequency(names, name) > 1 && rawNames.stream().anyMatch(n -> n.contains("+") && name.equals(name(n, dataType)))) {
                enumVars.get(i).put("name", name(rawNames.get(i).replace("+", "_PLUS_"), dataType));
            }
        }

        // any other collision gets a numeric suffix
        var usedNames = new HashSet<String>();
        for (var enumVar : enumVars) {
            var name = (String) enumVar.get("name");
            var uniqueName = name;
            for (int i = 2; !usedNames.add(uniqueName); i++) {
                uniqueName = name + "_" + i;
            }
            enumVar.put("name", uniqueName);
        }
    }

    String name(String value, String datatype) {
        if (value.length() == 0) {
            return "EMPTY";
        }

        // for symbol, e.g. $, #
        if (symbolNames.get(value) != null) {
            return symbolNames.get(value).toUpperCase(Locale.ROOT);
        }

        value = CyrillicNames.toLatin(value);
        String upperSnakeCase = getUpperSnakeCase(value, Locale.ROOT);

        // number
        if ("Integer".equals(datatype) || "Int".equals(datatype) || "Long".equals(datatype) ||
            "Float".equals(datatype) || "Double".equals(datatype) || "BigDecimal".equals(datatype)) {
            String varName = "NUMBER_" + upperSnakeCase;
            varName = varName.replaceAll("-", "MINUS_");
            varName = varName.replaceAll("\\+", "PLUS_");
            varName = varName.replaceAll("\\.", "_DOT_");
            return varName;
        }

        // string
        String var = upperSnakeCase.replaceAll("\\W+", "_").toUpperCase(Locale.ROOT);
        if (var.matches("\\d.*")) {
            return "_" + var;
        } else {
            return var;
        }
    }

    private String deprecatedName(String value, String datatype) {
        if (value.length() == 0) {
            return "EMPTY";
        }

        // for symbol, e.g. $, #
        if (symbolNames.get(value) != null) {
            return symbolNames.get(value).toUpperCase(Locale.ROOT);
        }

        value = CyrillicNames.toLatin(value);

        // number
        if ("Integer".equals(datatype) || "Int".equals(datatype) || "Long".equals(datatype) ||
            "Float".equals(datatype) || "Double".equals(datatype) || "BigDecimal".equals(datatype)) {
            String varName = "NUMBER_" + value;
            varName = varName.replaceAll("-", "MINUS_");
            varName = varName.replaceAll("\\+", "PLUS_");
            varName = varName.replaceAll("\\.", "_DOT_");
            return varName;
        }

        // string
        String var = value.replaceAll("\\W+", "_").toUpperCase(Locale.ROOT);
        if (var.matches("\\d.*")) {
            return "_" + var;
        } else {
            return var;
        }
    }

    private static String getUpperSnakeCase(String value, Locale locale) {
        return Arrays.stream(value.split("[^a-zA-Z0-9]"))
            .map(String::strip)
            .flatMap(s -> Arrays.stream(s.split("(?<=[\\d+])(?=[A-Za-z])|(?<=[a-z])(?=[A-Z\\d])|(?<=[A-Z])(?=[A-Z][a-z])|( +)"))) // too much, don't guarantee how it works
            .map(String::strip)
            .map(s -> s.toUpperCase(locale))
            .collect(Collectors.joining("_"));
    }

    @SuppressWarnings("unchecked")
    static void addDeprecatedNames(Map<String, Object> allowableValues) {
        List<Map<String, Object>> enumVars = (List<Map<String, Object>>) allowableValues.get("enumVars");
        if (enumVars == null) {
            return;
        }
        List<Map<String, Object>> enumVarsDeprecated = new ArrayList<>();
        for (Map<String, Object> enumVar : enumVars) {
            if (enumVar.containsKey("nameDeprecated")) {
                enumVarsDeprecated.add(Map.of("name", enumVar.get("nameDeprecated"),
                    "nameNew", enumVar.get("name"),
                    "value", enumVar.get("value")));
            }
        }

        if (!enumVarsDeprecated.isEmpty()) {
            allowableValues.put("enumVarsDeprecated", enumVarsDeprecated);
        }
    }
}
