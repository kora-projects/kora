package io.koraframework.database.annotation.processor.cassandra;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.FieldFactory;
import io.koraframework.annotation.processor.common.Visitors;
import io.koraframework.database.annotation.processor.AbstractRepositoryGenerator;
import io.koraframework.database.annotation.processor.DbUtils;
import io.koraframework.database.annotation.processor.QueryWithParameters;
import io.koraframework.database.annotation.processor.model.QueryParameter;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public class CassandraRepositoryGenerator extends AbstractRepositoryGenerator {

    public CassandraRepositoryGenerator(ProcessingEnvironment processingEnv) {
        super(processingEnv, CassandraTypes.CONNECTION, CassandraTypes.CONNECTION_FACTORY, CassandraTypes.PARAMETER_COLUMN_MAPPER, "_cassandraSession");
    }

    @Override
    public ClassName repositoryInterface() {
        return CassandraTypes.REPOSITORY;
    }

    @Override
    protected boolean isNativeType(TypeName typeName) {
        return CassandraNativeTypes.findNativeType(typeName) != null;
    }

    @Override
    protected MethodSpec generate(TypeElement repositoryElement, TypeSpec.Builder type, int methodNumber, ExecutableElement method, ExecutableType methodType, QueryWithParameters query, List<QueryParameter> parameters, @Nullable String resultMapperName, FieldFactory parameterMappers) {
        var mb = DbUtils.queryMethodBuilder(method, methodType);

        var queryContextFieldName = addQueryContext(type, query, methodNumber, method);
        mb.addStatement("var _query = $L", queryContextFieldName);

        var batchParam = parameters.stream().filter(QueryParameter.BatchParameter.class::isInstance).findFirst().orElse(null);
        final String profile;
        var profileAnnotation = AnnotationUtils.findAnnotation(method, CassandraTypes.CASSANDRA_PROFILE);
        if (profileAnnotation != null) {
            profile = AnnotationUtils.parseAnnotationValueWithoutDefault(profileAnnotation, "value");
        } else {
            profile = null;
        }
        var returnType = methodType.getReturnType();
        var isFuture = CommonUtils.isCompletionStage(returnType);
        mb.addStatement("var _observation = this._cassandraSession.telemetry().observe(_query)");
        mb.addStatement("var _session = this._cassandraSession.currentSession()");
        if (isFuture) {
            mb.addCode("return ");
            CommonUtils.observe(mb, "_observation", "call", b -> {
                b.addStatement("_observation.observeConnection()");
                b.add("return _session.prepareAsync(_query.sql()).thenCompose(_st -> ");
                CommonUtils.observe(b, "_observation", "call", st -> {
                    st.addStatement("var _stmt = _st.boundStatementBuilder()");
                    if (profile != null) {
                        st.addStatement("_stmt.setExecutionProfileName($S)", profile);
                    }
                    st.add(StatementSetterGenerator.generate(method, query, parameters, batchParam, parameterMappers));
                    st.addStatement("_observation.observeStatement()");

                    if (CommonUtils.isVoid(((DeclaredType) returnType).getTypeArguments().get(0))) {
                        st.add("return _session.executeAsync(_s).thenApply(_rs -> (Void)null)");
                    } else {
                        Objects.requireNonNull(resultMapperName, () -> "Illegal State occurred when expected to get result mapper, but got null in " + method.getEnclosingElement().getSimpleName() + "#" + method.getSimpleName());
                        st.add("return _session.executeAsync(_s).thenCompose($N::apply)", resultMapperName);
                    }
                    var whenComplete = CommonUtils.observe("_observation", "run", o -> {
                        o.addStatement("if (_error != null) _observation.observeError(_error)");
                        o.addStatement("_observation.end()");
                    });
                    st.add(".whenComplete((_result, _error) -> $L)", whenComplete);
                    st.add(";");
                });
                b.add(");\n");
            });
            // the observe(...) wrapper yields whatever the lambda returns, and the chain inside it is a
            // CompletionStage; converting inside the lambda would make R unresolvable against the
            // declared CompletableFuture return type
            if (((DeclaredType) returnType).asElement().toString().equals(CompletableFuture.class.getCanonicalName())) {
                mb.addCode(".toCompletableFuture()");
            }
        } else {
            if (method.getReturnType().getKind() != TypeKind.VOID) {
                mb.addCode("return ");
            }
            CommonUtils.observe(mb, "_observation", method.getReturnType().getKind() == TypeKind.VOID ? "run" : "call", b -> {
                b.addStatement("_observation.observeConnection()");
                b.addStatement("var _stmt = _session.prepare(_query.sql()).boundStatementBuilder()");
                if (profile != null) {
                    b.addStatement("_stmt.setExecutionProfileName($S)", profile);
                }
                b.add(StatementSetterGenerator.generate(method, query, parameters, batchParam, parameterMappers));
                b.addStatement("_observation.observeStatement()");
                b.beginControlFlow("try");
                b.addStatement("var _rs = _session.execute(_s)");
                if (returnType.getKind() != TypeKind.VOID) {
                    Objects.requireNonNull(resultMapperName, () -> "Illegal State occurred when expected to get result mapper, but got null in " + method.getEnclosingElement().getSimpleName() + "#" + method.getSimpleName());
                    b.addStatement("return $N.apply(_rs)", resultMapperName);
                }
                b.nextControlFlow("catch (Exception _e)")
                    .addStatement("_observation.observeError(_e)")
                    .addStatement("throw _e");
                b.nextControlFlow("finally")
                    .addStatement("_observation.end()")
                    .endControlFlow();
            });
        }
        mb.addCode(";\n");

        return mb.build();
    }


    @Override
    protected Optional<DbUtils.Mapper> parseResultMapper(ExecutableElement method, ExecutableType methodType, List<QueryParameter> parameters) {
        for (var parameter : parameters) {
            if (parameter instanceof QueryParameter.BatchParameter) {
                return Optional.empty();
            }
        }
        var returnType = methodType.getReturnType();
        var mappings = CommonUtils.parseMapping(method);
        var resultSetMapper = mappings.getMapping(CassandraTypes.RESULT_SET_MAPPER);
        var rowMapper = mappings.getMapping(CassandraTypes.ROW_MAPPER);
        if (CommonUtils.isCompletionStage(returnType)) {
            var futureParam = Visitors.visitDeclaredType(returnType, dt -> dt.getTypeArguments().get(0));
            if (CommonUtils.isVoid(futureParam)) {
                return Optional.empty();
            }
            var mapperType = ParameterizedTypeName.get(CassandraTypes.ASYNC_RESULT_SET_MAPPER, TypeName.get(futureParam));
            if (rowMapper != null) {
                if (CommonUtils.isList(futureParam)) {
                    return Optional.of(new DbUtils.Mapper(rowMapper.mapperClass(), mapperType, rowMapper.mapperTag(), c -> CodeBlock.of("$T.list($L)", CassandraTypes.ASYNC_RESULT_SET_MAPPER, c)));
                } else {
                    return Optional.of(new DbUtils.Mapper(rowMapper.mapperClass(), mapperType, rowMapper.mapperTag(), c -> CodeBlock.of("$T.one($L)", CassandraTypes.ASYNC_RESULT_SET_MAPPER, c)));
                }
            }
            return Optional.of(new DbUtils.Mapper(mapperType, null));
        }
        if (returnType.getKind() == TypeKind.VOID) {
            return Optional.empty();
        }
        var mapperType = ParameterizedTypeName.get(CassandraTypes.RESULT_SET_MAPPER, TypeName.get(returnType).box());
        if (resultSetMapper != null) {
            return Optional.of(new DbUtils.Mapper(resultSetMapper.mapperClass(), mapperType, resultSetMapper.mapperTag()));
        }
        if (rowMapper != null) {
            if (CommonUtils.isList(returnType)) {
                return Optional.of(new DbUtils.Mapper(rowMapper.mapperClass(), mapperType, rowMapper.mapperTag(), c -> CodeBlock.of("$T.listResultSetMapper($L)", CassandraTypes.RESULT_SET_MAPPER, c)));
            } else if (CommonUtils.isOptional(returnType)) {
                return Optional.of(new DbUtils.Mapper(rowMapper.mapperClass(), mapperType, rowMapper.mapperTag(), c -> CodeBlock.of("$T.optionalResultSetMapper($L)", CassandraTypes.RESULT_SET_MAPPER, c)));
            } else {
                return Optional.of(new DbUtils.Mapper(rowMapper.mapperClass(), mapperType, rowMapper.mapperTag(), c -> CodeBlock.of("$T.singleResultSetMapper($L)", CassandraTypes.RESULT_SET_MAPPER, c)));
            }
        }
        return Optional.of(new DbUtils.Mapper(mapperType, null));
    }
}
