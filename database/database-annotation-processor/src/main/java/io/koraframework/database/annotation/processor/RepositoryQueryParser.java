package io.koraframework.database.annotation.processor;

import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.database.annotation.processor.model.QueryParameter;
import io.koraframework.database.processor.common.MethodParameter;
import io.koraframework.database.processor.common.QueryParameterException;
import io.koraframework.database.processor.common.QueryWithParameters;

import javax.annotation.processing.Filer;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.Types;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class RepositoryQueryParser {

    public static QueryWithParameters parse(Filer filer,
                                            Types types,
                                            String rawSql,
                                            List<QueryParameter> parameters,
                                            DeclaredType repositoryType,
                                            ExecutableElement method) {
        if (rawSql.startsWith("classpath:/")) {
            var path = rawSql.substring(11);
            var i = path.lastIndexOf("/");
            final String packageName;
            final String resourceName;
            if (i > 0) {
                packageName = path.substring(0, i).replace('/', '.');
                resourceName = path.substring(i + 1);
            } else {
                packageName = "";
                resourceName = path;
            }
            try (var is = filer.getResource(StandardLocation.SOURCE_PATH, packageName, resourceName).openInputStream()) {
                rawSql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                try (var is = filer.getResource(StandardLocation.CLASS_PATH, packageName, resourceName).openInputStream()) {
                    rawSql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                } catch (IOException e1) {
                    e.addSuppressed(e1);
                    throw new ProcessingErrorException("""
                        SQL query resource wasn't found:
                          %s

                        Problem:
                          Query starts with classpath:/ but the resource can't be read from SOURCE_PATH or CLASS_PATH.

                        Hint:
                          Resource path is resolved relative to source/classpath roots after the classpath:/ prefix.

                        Fix:
                          Check that the SQL file exists, the path is correct, and the resource is included in the module sources/resources.
                        """.formatted(rawSql), method);
                }
            }
        }

        rawSql = rawSql.strip();

        var sql = new QueryMacrosParser(types).parse(rawSql, repositoryType, method);
        var methodParameters = parameters.stream()
            .map(RepositoryQueryParser::toMethodParameter)
            .toList();
        try {
            return QueryWithParameters.parse(sql, methodParameters);
        } catch (QueryParameterException e) {
            var parameterIndex = e.parameterIndex();
            Element element = parameterIndex == null ? method : parameters.get(parameterIndex).variable();
            throw new ProcessingErrorException(e.getMessage(), element);
        }
    }

    private static MethodParameter toMethodParameter(QueryParameter parameter) {
        return switch (parameter) {
            case QueryParameter.ConnectionParameter connection -> new MethodParameter.Connection();
            case QueryParameter.SimpleParameter simple -> new MethodParameter.Simple(simple.name());
            case QueryParameter.EntityParameter entity -> new MethodParameter.Entity(entity.name(), entity.entity().columns().stream()
                .map(column -> column.queryParameterName(entity.name()))
                .toList());
            case QueryParameter.BatchParameter batch -> toMethodParameter(batch.parameter());
        };
    }
}
