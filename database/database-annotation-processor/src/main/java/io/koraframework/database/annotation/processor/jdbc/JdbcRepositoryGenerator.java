package io.koraframework.database.annotation.processor.jdbc;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.*;
import io.koraframework.database.annotation.processor.AbstractRepositoryGenerator;
import io.koraframework.database.annotation.processor.DbUtils;
import io.koraframework.database.annotation.processor.DbUtils.Mapper;
import io.koraframework.database.annotation.processor.QueryWithParameters;
import io.koraframework.database.annotation.processor.model.QueryParameter;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.LongStream;

public final class JdbcRepositoryGenerator extends AbstractRepositoryGenerator {

    public JdbcRepositoryGenerator(ProcessingEnvironment processingEnv) {
        super(processingEnv, JdbcTypes.CONNECTION, JdbcTypes.CONNECTION_FACTORY, JdbcTypes.PARAMETER_COLUMN_MAPPER, "_jdbcExecutor");
    }

    @Override
    protected boolean isNativeType(TypeName typeName) {
        return JdbcNativeTypes.findNativeType(typeName) != null;
    }

    @Override
    protected Optional<Mapper> parseResultMapper(ExecutableElement method, ExecutableType methodType, List<QueryParameter> parameters) {
        var returnType = methodType.getReturnType();
        if (CommonUtils.isVoid(returnType)) {
            return Optional.empty();
        }
        if (returnType.toString().equals(DbUtils.UPDATE_COUNT.canonicalName())) {
            return Optional.empty();
        }

        var batchParam = parameters.stream().filter(QueryParameter.BatchParameter.class::isInstance).findFirst().orElse(null);
        var generatedKeys = AnnotationUtils.isAnnotationPresent(method, DbUtils.ID_ANNOTATION);
        if (batchParam != null && !generatedKeys) {
            // either void or update count, no way to parse results from db with jdbc api
            if (ArrayTypeName.of(int.class).equals(TypeName.get(returnType))) {
                return Optional.empty();
            } else if (ArrayTypeName.of(long.class).equals(TypeName.get(returnType))) {
                return Optional.empty();
            } else {
                throw new ProcessingErrorException(batchReturnTypeError(method, returnType), method);
            }
        }
        var mappings = CommonUtils.parseMapping(method);
        var mapperType = ParameterizedTypeName.get(JdbcTypes.RESULT_SET_MAPPER, TypeName.get(returnType).box());
        var resultSetMapper = mappings.getMapping(JdbcTypes.RESULT_SET_MAPPER);
        if (resultSetMapper != null) {
            return Optional.of(new Mapper(resultSetMapper.mapperClass(), mapperType, mappings.tag()));
        }

        var rowMapper = mappings.getMapping(JdbcTypes.ROW_MAPPER);
        if (rowMapper != null) {
            if (CommonUtils.isList(returnType)) {
                return Optional.of(new Mapper(rowMapper.mapperClass(), mapperType, mappings.tag(), c -> CodeBlock.of("$T.listResultSetMapper($L)", JdbcTypes.RESULT_SET_MAPPER, c)));
            } else if (CommonUtils.isOptional(returnType)) {
                return Optional.of(new Mapper(rowMapper.mapperClass(), mapperType, mappings.tag(), c -> CodeBlock.of("$T.optionalResultSetMapper($L)", JdbcTypes.RESULT_SET_MAPPER, c)));
            } else {
                return Optional.of(new Mapper(rowMapper.mapperClass(), mapperType, mappings.tag(), c -> CodeBlock.of("$T.singleResultSetMapper($L)", JdbcTypes.RESULT_SET_MAPPER, c)));
            }
        }
        return Optional.of(new Mapper(mapperType, mappings.tag()));
    }

    @Override
    public ClassName repositoryInterface() {
        return JdbcTypes.JDBC_REPOSITORY;
    }

    @Override
    public MethodSpec generate(TypeElement repositoryElement, TypeSpec.Builder type, int methodNumber, ExecutableElement method, ExecutableType methodType, QueryWithParameters query, List<QueryParameter> parameters, @Nullable String resultMapperName, FieldFactory parameterMappers) {
        var batchParam = parameters.stream().filter(QueryParameter.BatchParameter.class::isInstance).findFirst().orElse(null);
        var mb = DbUtils.queryMethodBuilder(method, methodType);
        var returnType = methodType.getReturnType();
        var connection = parameters.stream().filter(QueryParameter.ConnectionParameter.class::isInstance).findFirst()
            .map(p -> CodeBlock.of("$L", p.variable()))
            .orElse(CodeBlock.of("this._jdbcExecutor.currentConnection()"));

        var queryContextFieldName = addQueryContext(type, query, methodNumber, method);
        mb.addStatement("var _query = $L", queryContextFieldName);
        mb.addStatement("var _observation = this._jdbcExecutor.telemetry().observe(_query)");
        if (methodType.getReturnType().getKind() != TypeKind.VOID) {
            mb.addCode("return ");
        }
        CommonUtils.observe(mb, "_observation", methodType.getReturnType().getKind() == TypeKind.VOID ? "run" : "call", b -> {
            b.add("""
                var _conToUse = $L;
                $T _conToClose;
                if (_conToUse == null) {
                    _conToUse = this._jdbcExecutor.acquireConnection();
                    _conToClose = _conToUse;
                } else {
                    _conToClose = null;
                }
                """, connection, JdbcTypes.CONNECTION);
            var generatedKeys = AnnotationUtils.isAnnotationPresent(method, DbUtils.ID_ANNOTATION);
            if (generatedKeys) {
                b.beginControlFlow("try (_conToClose; var _stmt = _conToUse.prepareStatement(_query.sql(), $T.RETURN_GENERATED_KEYS))", Statement.class);
            } else {
                b.beginControlFlow("try (_conToClose; var _stmt = _conToUse.prepareStatement(_query.sql()))");
            }
            b.add(StatementSetterGenerator.generate(method, query, parameters, batchParam, parameterMappers));
            if (MethodUtils.isVoid(method)) {
                if (batchParam != null) {
                    b.addStatement("_stmt.executeBatch()");
                } else {
                    b.addStatement("_stmt.execute()");
                }
            } else if (batchParam != null) {
                if (returnType.toString().equals(DbUtils.UPDATE_COUNT.canonicalName())) {
                    b.addStatement("var _batchResult = _stmt.executeLargeBatch()");
                    b.addStatement("return new $T($T.of(_batchResult).sum())", DbUtils.UPDATE_COUNT, LongStream.class);
                } else if (returnType.toString().equals("long[]")) {
                    b.addStatement("var _batchResult = _stmt.executeLargeBatch()");
                    b.addStatement("return _batchResult");
                } else if (returnType.toString().equals("int[]")) {
                    b.addStatement("var _batchResult = _stmt.executeBatch()");
                    b.addStatement("return _batchResult");
                } else if (generatedKeys) {
                    var result = CommonUtils.isNullable(method) || method.getReturnType().getKind().isPrimitive()
                        ? CodeBlock.of("_result")
                        : CodeBlock.of("$T.requireNonNull(_result, $S)", Objects.class, "Result mapping is expected non-null, but was null");

                    b.addStatement("var _batchResult = _stmt.executeBatch()");
                    b.beginControlFlow("try (var _rs = _stmt.getGeneratedKeys())")
                        .addStatement("var _result = $L.apply(_rs)", resultMapperName)
                        .addStatement("return $L", result)
                        .endControlFlow();
                } else {
                    b.addStatement("var _batchResult = _stmt.executeBatch()");
                    b.addStatement("_telemetry.close(null)");
                }
            } else if (returnType.toString().equals(DbUtils.UPDATE_COUNT.canonicalName())) {
                b
                    .addStatement("var _updateCount = _stmt.executeLargeUpdate()")
                    .addStatement("return new $T(_updateCount)", DbUtils.UPDATE_COUNT);
            } else if (generatedKeys) {
                var result = CommonUtils.isNullable(method) || method.getReturnType().getKind().isPrimitive()
                    ? CodeBlock.of("_result")
                    : CodeBlock.of("$T.requireNonNull(_result, $S)", Objects.class, "Result mapping is expected non-null, but was null");

                b.add("_stmt.execute();\n");
                b.beginControlFlow("try (var _rs = _stmt.getGeneratedKeys())")
                    .addStatement("var _result = $L.apply(_rs)", resultMapperName)
                    .addStatement("return $L", result)
                    .endControlFlow();
            } else {
                var result = CommonUtils.isNullable(method) || method.getReturnType().getKind().isPrimitive()
                    ? CodeBlock.of("_result")
                    : CodeBlock.of("$T.requireNonNull(_result, $S)", Objects.class, "Result mapping is expected non-null, but was null");

                Objects.requireNonNull(resultMapperName, () -> "Illegal State occurred when expected to get result mapper, but got null in " + method.getEnclosingElement().getSimpleName() + "#" + method.getSimpleName());

                b.beginControlFlow("try (var _rs = _stmt.executeQuery())")
                    .addStatement("var _result = $L.apply(_rs)", resultMapperName)
                    .addStatement("return $L", result)
                    .endControlFlow();
            }
            b.nextControlFlow("catch (java.sql.SQLException e)")
                .addStatement("_observation.observeError(e)")
                .addStatement("throw new io.koraframework.database.jdbc.exception.UncheckedSqlException(e)");
            b.nextControlFlow("catch (Exception e)")
                .addStatement("_observation.observeError(e)")
                .addStatement("throw e");
            b.nextControlFlow("finally")
                .addStatement("_observation.end()")
                .endControlFlow();
        });
        mb.addCode(";\n");
        return mb.build();
    }

    private static String batchReturnTypeError(ExecutableElement method, TypeMirror returnType) {
        return """
            Invalid JDBC `@Batch` repository method return type: `%s`.

            Method `%s#%s` has a batch parameter, but JDBC batch execution cannot map arbitrary result rows.
            Supported return types without generated keys: `void`, `UpdateCount`, `int[]`, or `long[]`.
            Returning generated keys is supported only when the method is annotated with `@Id`.

            Fix: change the return type to one of the supported batch result types, or add `@Id` when the query returns database-generated ids.
            """.formatted(returnType, method.getEnclosingElement().getSimpleName(), method.getSimpleName());
    }
}
