package io.koraframework.database.annotation.processor.jdbc;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.FieldFactory;
import io.koraframework.database.annotation.processor.entity.DbEntity;
import io.koraframework.database.annotation.processor.jdbc.type.JdbcNativeTypes;
import io.koraframework.database.annotation.processor.jdbc.type.JdbcTypes;
import io.koraframework.database.annotation.processor.model.QueryParameter;
import io.koraframework.database.annotation.processor.model.QueryWithParameters;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.ExecutableElement;
import java.util.List;

import static io.koraframework.annotation.processor.common.CommonUtils.isNullable;

public class StatementSetterGenerator {

    public static CodeBlock generate(ExecutableElement method, QueryWithParameters sqlWithParameters, List<QueryParameter> parameters, @Nullable QueryParameter batchParam, FieldFactory parameterMappers) {
        var b = CodeBlock.builder();
        if (batchParam != null) {
            // one of Iterable<T>, Iterator<T>, Stream<T>
            b.add("for (var _i : $L) {$>\n", batchParam.variable());
        }
        for (int i = 0; i < parameters.size(); i++) {
            var parameter = parameters.get(i);
            if (parameter instanceof QueryParameter.ConnectionParameter) {
                continue;
            }
            var _i = i;
            var parameterName = parameter.name();
            if (parameter instanceof QueryParameter.BatchParameter batchParameter) {
                parameterName = "_i";
                parameter = batchParameter.parameter();
            }
            if (parameter instanceof QueryParameter.SimpleParameter nativeParameter) {
                var sqlParameter = sqlWithParameters.parameters()
                    .stream()
                    .filter(p -> p.methodIndex() == _i)
                    .findFirst()
                    .get();
                var mappingData = CommonUtils.parseMapping(parameter.variable());
                var mapping = mappingData.getMapping(JdbcTypes.PARAMETER_COLUMN_MAPPER);
                var nativeType = JdbcNativeTypes.findNativeType(TypeName.get(parameter.type()));
                if (mapping == null && nativeType != null) {
                    if (isNullable(parameter.variable())) {
                        b.add("if ($L != null) {$>", parameterName);
                        for (var idx : sqlParameter.sqlIndexes()) {
                            b.add("\n").add(nativeType.bind("_stmt", parameterName, idx + 1)).add(";");
                        }
                        b.add("$<\n} else {$>");
                        for (var idx : sqlParameter.sqlIndexes()) {
                            b.add("\n").add(nativeType.bindNull("_stmt", idx + 1)).add(";");
                        }
                        b.add("$<\n}\n");
                    } else {
                        for (var idx : sqlParameter.sqlIndexes()) {
                            b.add(nativeType.bind("_stmt", parameterName, idx + 1)).add(";\n");
                        }
                    }
                } else if (mapping != null && mapping.mapperClass() != null) {
                    var mapper = parameterMappers.get(JdbcTypes.PARAMETER_COLUMN_MAPPER, mapping, parameter.type());
                    for (var idx : sqlParameter.sqlIndexes()) {
                        b.add("$L.set(_stmt, $L, $L);\n", mapper, idx + 1, parameterName);
                    }
                } else {
                    var mapper = parameterMappers.get(JdbcTypes.PARAMETER_COLUMN_MAPPER, parameter.type(), parameter.variable());
                    for (var idx : sqlParameter.sqlIndexes()) {
                        b.add("$L.set(_stmt, $L, $L);\n", mapper, idx + 1, parameterName);
                    }
                }
            }
            if (parameter instanceof QueryParameter.EntityParameter ep) {
                for (var field : ep.entity().columns()) {
                    var sqlParameter = sqlWithParameters.find(field.queryParameterName(ep.name()));
                    if (sqlParameter == null || sqlParameter.sqlIndexes().isEmpty()) {
                        continue;
                    }
                    var accessor = CodeBlock.of("$N.$N()", parameterName, field.accessor()).toString();
                    var mappingData = CommonUtils.parseMapping(field.element());
                    var mapping = mappingData.getMapping(JdbcTypes.PARAMETER_COLUMN_MAPPER);
                    var nativeType = JdbcNativeTypes.findNativeType(TypeName.get(field.type()));
                    if (mapping == null && nativeType != null) {
                        boolean embeddedNullable = field.entityField() instanceof DbEntity.SimpleEntityField se
                                                   && se.nullable()
                                                   && se.element() != field.element();
                        if (embeddedNullable) {
                            b.add("if ($N.$N() != null) {$>\n", parameterName, field.entityField().accessor());
                        }
                        if (isNullable(field.element())) {
                            b.add("if ($L != null) {$>", accessor);
                            for (var idx : sqlParameter.sqlIndexes()) {
                                b.add("\n").add(nativeType.bind("_stmt", accessor, idx + 1)).add(";");
                            }
                            b.add("$<\n} else {$>");
                            for (var idx : sqlParameter.sqlIndexes()) {
                                b.add("\n").add(nativeType.bindNull("_stmt", idx + 1)).add(";");
                            }
                            b.add("$<\n}\n");
                        } else {
                            for (var idx : sqlParameter.sqlIndexes()) {
                                b.add(nativeType.bind("_stmt", accessor, idx + 1)).add(";\n");
                            }
                        }
                        if(embeddedNullable) {
                            b.add("$<} else {$>");
                            for (var idx : sqlParameter.sqlIndexes()) {
                                b.add("\n").add(nativeType.bindNull("_stmt", idx + 1)).add(";");
                            }
                            b.add("$<\n}\n");
                        }
                    } else if (mapping == null) {
                        boolean embeddedNullable = field.entityField() instanceof DbEntity.SimpleEntityField se
                                                   && se.nullable()
                                                   && se.element() != field.element();
                        if (embeddedNullable) {
                            b.add("if ($N.$N() != null) {$>\n", parameterName, field.entityField().accessor());
                        }
                        var mapper = parameterMappers.get(JdbcTypes.PARAMETER_COLUMN_MAPPER, field.type(), field.element());
                        for (var idx : sqlParameter.sqlIndexes()) {
                            b.add("$L.set(_stmt, $L, $L);\n", mapper, idx + 1, accessor);
                        }
                        if (embeddedNullable) {
                            b.add("$<} else {$>\n");
                            for (var idx : sqlParameter.sqlIndexes()) {
                                b.add("$L.set(_stmt, $L, null);\n", mapper, idx + 1);
                            }
                            b.add("$<}\n");
                        }
                    } else {
                        boolean embeddedNullable = field.entityField() instanceof DbEntity.SimpleEntityField se
                                                   && se.nullable()
                                                   && se.element() != field.element();
                        if (embeddedNullable) {
                            b.add("if ($N.$N() != null) {$>\n", parameterName, field.entityField().accessor());
                        }
                        var mapper = parameterMappers.get(JdbcTypes.PARAMETER_COLUMN_MAPPER, mapping, field.type());
                        for (var idx : sqlParameter.sqlIndexes()) {
                            b.add("$L.set(_stmt, $L, $L);\n", mapper, idx + 1, accessor);
                        }
                        if (embeddedNullable) {
                            b.add("$<} else {$>\n");
                            for (var idx : sqlParameter.sqlIndexes()) {
                                b.add("$L.set(_stmt, $L, null);\n", mapper, idx + 1);
                            }
                            b.add("$<}\n");
                        }
                    }
                }

                var sqlParameter = sqlWithParameters.find(ep.name());
                if (sqlParameter == null || sqlParameter.sqlIndexes().isEmpty()) {
                    continue;
                }

                var fieldAccessor = CodeBlock.of("$N", parameterName).toString();
                var mapping = CommonUtils.parseMapping(ep.entity().typeElement()).getMapping(JdbcTypes.PARAMETER_COLUMN_MAPPER);
                if (mapping != null && mapping.mapperClass() != null) {
                    for (var idx : sqlParameter.sqlIndexes()) {
                        var mapper = parameterMappers.get(JdbcTypes.PARAMETER_COLUMN_MAPPER, mapping, ep.type());
                        b.add("$L.set(_stmt, $L, $L);\n", mapper, idx + 1, fieldAccessor);
                    }
                } else {
                    for (var idx : sqlParameter.sqlIndexes()) {
                        var mapper = parameterMappers.get(JdbcTypes.PARAMETER_COLUMN_MAPPER, ep.type(), ep.entity().typeElement());
                        b.add("$L.set(_stmt, $L, $L);\n", mapper, idx + 1, fieldAccessor);
                    }
                }
            }
        }
        if (batchParam != null) {
            b.add("_stmt.addBatch();$<\n}\n");
        }
        return b.build();
    }
}
