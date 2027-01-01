package io.koraframework.database.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.FieldFactory;
import io.koraframework.database.annotation.processor.model.QueryParameter;
import io.koraframework.database.annotation.processor.model.QueryParameterParser;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Filer;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public abstract class AbstractRepositoryGenerator implements RepositoryGenerator {
    private final Types types;
    private final Elements elements;
    private final Filer filer;
    private final ClassName connection;
    private final ClassName connectionFactory;
    private final ClassName parameterColumnMapper;
    private final String executorFieldName;

    protected AbstractRepositoryGenerator(ProcessingEnvironment processingEnv, ClassName connection, ClassName connectionFactory, ClassName parameterColumnMapper, String executorFieldName) {
        this.types = processingEnv.getTypeUtils();
        this.elements = processingEnv.getElementUtils();
        this.filer = processingEnv.getFiler();
        this.connection = connection;
        this.connectionFactory = connectionFactory;
        this.parameterColumnMapper = parameterColumnMapper;
        this.executorFieldName = executorFieldName;
    }

    protected abstract boolean isNativeType(TypeName typeName);

    protected abstract Optional<DbUtils.Mapper> parseResultMapper(ExecutableElement method, ExecutableType methodType, List<QueryParameter> parameters);

    protected abstract MethodSpec generate(TypeElement repositoryElement, TypeSpec.Builder type, int methodNumber, ExecutableElement method, ExecutableType methodType, QueryWithParameters query, List<QueryParameter> parameters, @Nullable String resultMapperName, FieldFactory parameterMappers);

    @Override
    public TypeSpec generate(TypeElement repositoryElement, TypeSpec.Builder type, MethodSpec.Builder constructor) {
        var repositoryType = (DeclaredType) repositoryElement.asType();
        var queryMethods = DbUtils.findQueryMethods(this.types, this.elements, repositoryElement);
        this.enrichWithExecutor(repositoryElement, type, constructor);
        var resultMappers = new FieldFactory(this.types, elements, type, constructor, "_result_mapper_");
        var parameterMappers = new FieldFactory(this.types, elements, type, constructor, "_parameter_mapper_");

        int methodCounter = 1;
        for (var method : queryMethods) {
            var methodType = (ExecutableType) this.types.asMemberOf(repositoryType, method);
            var parameters = QueryParameterParser.parse(this.types, this.connection, this.parameterColumnMapper, method, methodType);
            var queryAnnotation = AnnotationUtils.findAnnotation(method, DbUtils.QUERY_ANNOTATION);
            var queryString = AnnotationUtils.<String>parseAnnotationValueWithoutDefault(queryAnnotation, "value");
            var query = QueryWithParameters.parse(filer, types, queryString, parameters, repositoryType, method);
            var resultMapperName = this.parseResultMapper(method, methodType, parameters)
                .map(rm -> DbUtils.addMapper(resultMappers, rm))
                .orElse(null);
            DbUtils.addMappers(parameterMappers, DbUtils.parseParameterMappers(
                parameters,
                query,
                this::isNativeType,
                this.parameterColumnMapper
            ));
            var methodSpec = this.generate(repositoryElement, type, methodCounter, method, methodType, query, parameters, resultMapperName, parameterMappers);
            type.addMethod(methodSpec);
            methodCounter++;
        }
        return type.addMethod(constructor.build()).build();
    }

    protected static String addQueryContext(TypeSpec.Builder type, QueryWithParameters query, int methodNumber, ExecutableElement method) {
        var sql = new StringBuilder(query.rawQuery());
        query.parameters().stream()
            .flatMap(p -> p.queryIndexes().stream())
            .sorted(Comparator.comparingInt(QueryWithParameters.QueryParameter.QueryIndex::start).reversed())
            .forEach(index -> sql.replace(index.start(), index.end(), "?"));
        var queryContextFieldName = "QUERY_CONTEXT_" + methodNumber;
        type.addField(
            FieldSpec.builder(DbUtils.QUERY_CONTEXT, queryContextFieldName, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("""
                    new $T(
                          $S,
                          $S,
                          $S
                        )""", DbUtils.QUERY_CONTEXT, query.rawQuery(), sql.toString(), DbUtils.operationName(method))
                .build());
        return queryContextFieldName;
    }

    public void enrichWithExecutor(TypeElement repositoryElement, TypeSpec.Builder builder, MethodSpec.Builder constructorBuilder) {
        builder.addField(this.connectionFactory, this.executorFieldName, Modifier.PRIVATE, Modifier.FINAL);
        builder.addSuperinterface(this.repositoryInterface());
        builder.addMethod(MethodSpec.methodBuilder("executor")
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addAnnotation(Override.class)
            .returns(this.connectionFactory)
            .addCode("return this." + this.executorFieldName + ";")
            .build());

        var executorTag = DbUtils.getTag(repositoryElement);
        if (executorTag != null) {
            constructorBuilder.addParameter(ParameterSpec.builder(this.connectionFactory, this.executorFieldName).addAnnotation(executorTag).build());
        } else {
            constructorBuilder.addParameter(this.connectionFactory, this.executorFieldName);
        }
        constructorBuilder.addStatement("this." + this.executorFieldName + " = " + this.executorFieldName);
    }
}
