package io.koraframework.database.processor.common;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

public record QueryWithParameters(String rawQuery, String sql, List<QueryParameter> parameters) {

    public record QueryParameter(String sqlParameterName, int methodIndex, List<Integer> sqlIndexes) {}

    @Nullable
    public QueryParameter find(String name) {
        for (var parameter : parameters) {
            if (parameter.sqlParameterName.equals(name)) {
                return parameter;
            }
        }
        return null;
    }

    @Nullable
    public QueryParameter find(int methodIndex) {
        for (var parameter : parameters) {
            if (parameter.methodIndex == methodIndex) {
                return parameter;
            }
        }
        return null;
    }

    public static QueryWithParameters parse(String rawQuery, List<MethodParameter> parameters) {
        var sqlParameters = findSqlParameters(rawQuery);
        validateSqlPlaceholders(sqlParameters, parameters);

        var sqlIndexes = IntStream.range(0, sqlParameters.size())
            .boxed()
            .collect(Collectors.groupingBy(i -> sqlParameters.get(i).name(), Collectors.toUnmodifiableList()));

        var params = new ArrayList<QueryParameter>();
        for (int i = 0; i < parameters.size(); i++) {
            switch (parameters.get(i)) {
                case MethodParameter.Connection() -> {}
                case MethodParameter.Simple(var name) -> params.addAll(bindParameter(sqlIndexes, i, name, Stream.of(name)));
                case MethodParameter.Entity(var name, var fields) -> params.addAll(bindParameter(sqlIndexes, i, name, Stream.concat(fields.stream(), Stream.of(name))));
            }
        }

        var sql = new StringBuilder(rawQuery);
        for (var sqlParameter : sqlParameters.reversed()) {
            sql.replace(sqlParameter.start(), sqlParameter.end(), "?");
        }

        return new QueryWithParameters(rawQuery, sql.toString(), List.copyOf(params));
    }

    private static List<QueryParameter> bindParameter(Map<String, List<Integer>> sqlIndexes, int methodIndex, String parameterName, Stream<String> placeholders) {
        var result = placeholders
            .filter(sqlIndexes::containsKey)
            .map(placeholder -> new QueryParameter(placeholder, methodIndex, sqlIndexes.get(placeholder)))
            .toList();
        if (result.isEmpty()) {
            throw new QueryParameterException("""
                Query parameter is unused:
                  %s

                Problem:
                  Method parameter wasn't found in SQL query placeholders.

                Hint:
                  Parameters are matched by ':name'. Entity parameters are matched by their field placeholders, for example ':entity.field'.

                Fix:
                  Add ':%s' to the query, rename the method parameter to match the SQL placeholder, or remove the unused parameter.
                """.formatted(parameterName, parameterName).stripTrailing(), methodIndex);
        }
        return result;
    }

    private static void validateSqlPlaceholders(List<SqlParameter> sqlParameters, List<MethodParameter> parameters) {
        var availableParameters = new LinkedHashSet<String>();
        var availableEntityFields = new HashMap<String, List<String>>();
        for (var parameter : parameters) {
            switch (parameter) {
                case MethodParameter.Connection() -> {}
                case MethodParameter.Simple(var name) -> availableParameters.add(name);
                case MethodParameter.Entity(var name, var fields) -> {
                    availableParameters.add(name);
                    availableParameters.addAll(fields);
                    availableEntityFields.put(name, fields);
                }
            }
        }

        for (var sqlParameter : sqlParameters) {
            var placeholder = sqlParameter.name();
            if (availableParameters.contains(placeholder)) {
                continue;
            }
            var dotIndex = placeholder.indexOf('.');
            if (dotIndex > 0) {
                var rootName = placeholder.substring(0, dotIndex);
                var entityFields = availableEntityFields.get(rootName);
                if (entityFields != null) {
                    throw new QueryParameterException("""
                        SQL query placeholder has no matching entity field:
                          :%s

                        Problem:
                          Query contains ':%s', but parameter '%s' has no mapped field with this name.

                        Available fields for parameter '%s':
                        %s

                        Hint:
                          Entity fields are matched as ':entity.field'. Embedded fields use the same dotted form.

                        Fix:
                          Rename ':%s' to one of the available fields, or add the missing field to the entity.
                        """.formatted(placeholder, placeholder, rootName, rootName, formatAvailable(entityFields), placeholder).stripTrailing(), null);
                }
            }
            throw new QueryParameterException("""
                SQL query placeholder has no matching method parameter:
                  :%s

                Problem:
                  Query contains ':%s', but repository method has no parameter or entity field with this name.

                Available parameters:
                %s

                Hint:
                  Parameters are matched by ':name'. Entity fields are matched as ':entity.field'.

                Fix:
                  Rename ':%s' to one of the available parameters, add a method parameter named '%s', or use the correct entity field placeholder.
                """.formatted(placeholder, placeholder, formatAvailable(availableParameters), placeholder, placeholder).stripTrailing(), null);
        }
    }

    private static String formatAvailable(Collection<String> names) {
        if (names.isEmpty()) {
            return "  - <none>";
        }
        return names.stream()
            .map(name -> "  - :" + name)
            .collect(Collectors.joining("\n"));
    }

    private static List<SqlParameter> findSqlParameters(String sql) {
        var result = new ArrayList<SqlParameter>();
        for (int i = 0; i < sql.length(); i++) {
            var c = sql.charAt(i);
            if (c == '\'' || c == '"') {
                i = skipQuoted(sql, i, c);
                continue;
            }
            if (c == '`') {
                i = skipUntil(sql, i, '`');
                continue;
            }
            if (c == '[' && isBracketQuotedIdentifierStart(sql, i)) {
                i = skipUntil(sql, i, ']');
                continue;
            }
            if (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                i = skipLineComment(sql, i);
                continue;
            }
            if (c == '/' && i + 1 < sql.length() && sql.charAt(i + 1) == '*') {
                i = skipBlockComment(sql, i);
                continue;
            }
            if (c == '$') {
                var dollarQuoteEnd = skipDollarQuoted(sql, i);
                if (dollarQuoteEnd > i) {
                    i = dollarQuoteEnd;
                    continue;
                }
            }
            if (c != ':') {
                continue;
            }
            if (i + 1 < sql.length() && sql.charAt(i + 1) == ':' || i > 0 && sql.charAt(i - 1) == ':') {
                continue;
            }
            var nameStart = i + 1;
            if (nameStart >= sql.length() || !isNameStart(sql.charAt(nameStart))) {
                continue;
            }
            var nameEnd = nameStart + 1;
            while (nameEnd < sql.length()) {
                var current = sql.charAt(nameEnd);
                if (isNamePart(current)) {
                    nameEnd++;
                    continue;
                }
                if (current == '.' && nameEnd + 1 < sql.length() && isNameStart(sql.charAt(nameEnd + 1))) {
                    nameEnd += 2;
                    while (nameEnd < sql.length() && isNamePart(sql.charAt(nameEnd))) {
                        nameEnd++;
                    }
                    continue;
                }
                break;
            }
            result.add(new SqlParameter(sql.substring(nameStart, nameEnd), i, nameEnd));
            i = nameEnd - 1;
        }
        return result;
    }

    private static int skipQuoted(String sql, int start, char quote) {
        for (int i = start + 1; i < sql.length(); i++) {
            if (sql.charAt(i) == quote) {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                    i++;
                    continue;
                }
                return i;
            }
        }
        return sql.length() - 1;
    }

    private static int skipUntil(String sql, int start, char end) {
        for (int i = start + 1; i < sql.length(); i++) {
            if (sql.charAt(i) == end) {
                return i;
            }
        }
        return sql.length() - 1;
    }

    private static boolean isBracketQuotedIdentifierStart(String sql, int start) {
        var previous = start - 1;
        while (previous >= 0 && Character.isWhitespace(sql.charAt(previous))) {
            previous--;
        }
        if (previous < 0) {
            return true;
        }
        var c = sql.charAt(previous);
        return c == '.' || c == ',' || c == '(' || c == '=' || c == '+' || c == '-' || c == '*' || c == '/' || c == '<' || c == '>';
    }

    private static int skipLineComment(String sql, int start) {
        for (int i = start + 2; i < sql.length(); i++) {
            var c = sql.charAt(i);
            if (c == '\n' || c == '\r') {
                return i;
            }
        }
        return sql.length() - 1;
    }

    private static int skipBlockComment(String sql, int start) {
        for (int i = start + 2; i + 1 < sql.length(); i++) {
            if (sql.charAt(i) == '*' && sql.charAt(i + 1) == '/') {
                return i + 1;
            }
        }
        return sql.length() - 1;
    }

    private static int skipDollarQuoted(String sql, int start) {
        var tagEnd = start + 1;
        while (tagEnd < sql.length()) {
            var c = sql.charAt(tagEnd);
            if (c == '$') {
                break;
            }
            if (!isNamePart(c)) {
                return start;
            }
            tagEnd++;
        }
        if (tagEnd >= sql.length() || sql.charAt(tagEnd) != '$') {
            return start;
        }
        var tag = sql.substring(start, tagEnd + 1);
        var end = sql.indexOf(tag, tagEnd + 1);
        return end < 0 ? sql.length() - 1 : end + tag.length() - 1;
    }

    private static boolean isNameStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private record SqlParameter(String name, int start, int end) {}
}
