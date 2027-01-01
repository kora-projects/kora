package io.koraframework.database.annotation.processor.cassandra;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.FieldFactory;
import io.koraframework.database.annotation.processor.QueryWithParameters;
import io.koraframework.database.annotation.processor.model.QueryParameter;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Objects;

public class StatementSetterGenerator {
    public static CodeBlock generate(ExecutableElement method, QueryWithParameters sqlWithParameters, List<QueryParameter> parameters, @Nullable QueryParameter batchParam, FieldFactory parameterMappers) {
        var b = CodeBlock.builder();
        if (batchParam != null) {
            b.add("var _batch = $T.builder($T.UNLOGGED);\n", CassandraTypes.BATCH_STATEMENT, CassandraTypes.DEFAULT_BATCH_TYPE);
            b.add("for (var _param_$L : $L) {$>\n", batchParam.name(), batchParam.name());
        }
        for (int i = 0; i < parameters.size(); i++) {
            var parameter = parameters.get(i);
            if (parameter instanceof QueryParameter.ConnectionParameter) {
                continue;
            }
            var parameterName = parameter.name();
            if (parameter instanceof QueryParameter.BatchParameter batchParameter) {
                parameter = batchParameter.parameter();
                parameterName = "_param_" + parameter.name();
            }
            if (parameter instanceof QueryParameter.SimpleParameter nativeParameter) {
                var isNullable = CommonUtils.isNullable(parameter.variable());
                var sqlParameter = Objects.requireNonNull(sqlWithParameters.find(i));
                if (isNullable) {
                    beginNullCheck(b, parameter.variable(), sqlParameter.sqlIndexes());
                }
                bindColumn(b, parameter.type(), parameter.variable(), parameterName, parameter.variable(), sqlParameter.sqlIndexes(), parameterMappers);
                if (isNullable) {
                    b.add("$<\n}\n");
                }
            }
            if (parameter instanceof QueryParameter.EntityParameter ep) {
                for (var field : ep.entity().columns()) {
                    var isNullable = field.isNullable();
                    var sqlParameter = sqlWithParameters.find(field.queryParameterName(ep.name()));
                    if (sqlParameter == null || sqlParameter.sqlIndexes().isEmpty()) {
                        continue;
                    }
                    var fieldAccessor = CodeBlock.of("$N.$N()", parameterName, field.accessor()).toString();
                    if (isNullable) {
                        beginNullCheck(b, fieldAccessor, sqlParameter.sqlIndexes());
                    }
                    bindColumn(b, field.type(), field.element(), fieldAccessor, fieldAccessor, sqlParameter.sqlIndexes(), parameterMappers);
                    if (isNullable) {
                        b.add("$<\n}\n");
                    }
                }

                var sqlParameter = sqlWithParameters.find(ep.name());
                if (sqlParameter == null || sqlParameter.sqlIndexes().isEmpty()) {
                    continue;
                }

                var isNullable = CommonUtils.isNullable(ep.variable());
                var fieldAccessor = CodeBlock.of("$N", parameterName).toString();
                if (isNullable) {
                    beginNullCheck(b, fieldAccessor, sqlParameter.sqlIndexes());
                }

                var mapping = CommonUtils.parseMapping(ep.entity().typeElement()).getMapping(CassandraTypes.PARAMETER_COLUMN_MAPPER);
                applyMapper(b, mapping, ep.type(), ep.entity().typeElement(), fieldAccessor, sqlParameter.sqlIndexes(), parameterMappers);
                if (isNullable) {
                    b.add("$<\n}\n");
                }
            }
        }
        if (batchParam != null) {
            b.addStatement("var _builtStatement = _stmt.build()");
            b.addStatement("_batch.addStatement(_builtStatement)");
            b.add("_stmt = new $T(_builtStatement);$<\n}\n", ClassName.get("com.datastax.oss.driver.api.core.cql", "BoundStatementBuilder"));
            b.add("var _s = _batch.build();\n");
        } else {
            b.add("var _s = _stmt.build();\n");
        }
        return b.build();
    }

    private static void beginNullCheck(CodeBlock.Builder b, Object value, List<Integer> sqlIndexes) {
        b.add("if ($L == null) {\n", value);
        for (var idx : sqlIndexes) {
            b.add("  _stmt.setToNull($L);\n", idx);
        }
        b.add("} else {$>\n");
    }

    private static void bindColumn(CodeBlock.Builder b, TypeMirror type, Element element, String nativeValue, Object mapperValue, List<Integer> sqlIndexes, FieldFactory parameterMappers) {
        var nativeType = CassandraNativeTypes.findNativeType(TypeName.get(type));
        var mapping = CommonUtils.parseMapping(element).getMapping(CassandraTypes.PARAMETER_COLUMN_MAPPER);
        if (nativeType != null && mapping == null) {
            for (var idx : sqlIndexes) {
                b.add(nativeType.bind("_stmt", nativeValue, idx)).add(";\n");
            }
        } else {
            applyMapper(b, mapping, type, element, mapperValue, sqlIndexes, parameterMappers);
        }
    }

    private static void applyMapper(CodeBlock.Builder b, CommonUtils.@Nullable MappingData mapping, TypeMirror type, Element element, Object value, List<Integer> sqlIndexes, FieldFactory parameterMappers) {
        for (var idx : sqlIndexes) {
            var mapper = mapping != null && mapping.mapperClass() != null
                ? parameterMappers.get(CassandraTypes.PARAMETER_COLUMN_MAPPER, mapping, type)
                : parameterMappers.get(CassandraTypes.PARAMETER_COLUMN_MAPPER, type, element);
            b.add("$L.apply(_stmt, $L, $L);\n", mapper, idx, value);
        }
    }
}
