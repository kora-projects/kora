package io.koraframework.database.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.*;
import io.koraframework.database.annotation.processor.entity.DbEntity;
import io.koraframework.database.annotation.processor.model.QueryParameter;
import io.koraframework.kora.app.annotation.processor.extension.ExtensionResult;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Filer;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;


public class DbUtils {
    public static final ClassName QUERY_ANNOTATION = ClassName.get("io.koraframework.database.common.annotation", "Query");
    public static final ClassName REPOSITORY_ANNOTATION = ClassName.get("io.koraframework.database.common.annotation", "Repository");
    public static final ClassName BATCH_ANNOTATION = ClassName.get("io.koraframework.database.common.annotation", "Batch");
    public static final ClassName COLUMN_ANNOTATION = ClassName.get("io.koraframework.database.common.annotation", "Column");
    public static final ClassName ID_ANNOTATION = ClassName.get("io.koraframework.database.common.annotation", "Id");
    public static final ClassName TABLE_ANNOTATION = ClassName.get("io.koraframework.database.common.annotation", "Table");
    public static final ClassName EMBEDDED_ANNOTATION = ClassName.get("io.koraframework.database.common.annotation", "Embedded");
    public static final ClassName ENTITY_CONSTRUCTOR_ANNOTATION = ClassName.get("io.koraframework.database.common.annotation", "EntityConstructor");
    public static final ClassName QUERY_CONTEXT = ClassName.get("io.koraframework.database.common", "QueryContext");
    public static final ClassName UPDATE_COUNT = ClassName.get("io.koraframework.database.common", "UpdateCount");

    public static List<ExecutableElement> findQueryMethods(Types types, Elements elements, TypeElement repositoryElement) {
        return DbUtils.collectInterfaces(types, repositoryElement).stream()
            .flatMap(type -> type.getEnclosedElements()
                .stream()
                .filter(e -> e.getKind() == ElementKind.METHOD)
                .filter(e -> !e.getModifiers().contains(Modifier.STATIC))
                .filter(e -> !e.getModifiers().contains(Modifier.PRIVATE))
                .filter(e -> e.getModifiers().contains(Modifier.ABSTRACT)))
            .map(ExecutableElement.class::cast)
            .filter(e -> AnnotationUtils.findAnnotation(elements, e, QUERY_ANNOTATION) != null)
            .toList();
    }

    public static MethodSpec.Builder queryMethodBuilder(ExecutableElement method, ExecutableType methodType) {
        var b = CommonUtils.overridingKeepAop(method, methodType);
        if (method.getModifiers().contains(Modifier.PROTECTED)) {
            b.addModifiers(Modifier.PROTECTED);
        }
        if (method.getModifiers().contains(Modifier.PUBLIC)) {
            b.addModifiers(Modifier.PUBLIC);
        }
        for (var thrownType : method.getThrownTypes()) {
            b.addException(TypeName.get(thrownType));
        }
        return b;
    }

    @Nullable
    public static AnnotationSpec getTag(TypeElement repositoryElement) {
        var repositoryAnnotation = AnnotationUtils.findAnnotation(repositoryElement, DbUtils.REPOSITORY_ANNOTATION);
        var executorTag = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(repositoryAnnotation, "executorTag");
        if (executorTag == null) {
            return null;
        }
        return TagUtils.makeAnnotationSpec(executorTag);
    }

    static Set<TypeElement> collectInterfaces(Types types, TypeElement typeElement) {
        var result = new HashSet<TypeElement>();
        collectInterfaces(types, result, typeElement);
        return result;
    }

    private static void collectInterfaces(Types types, Set<TypeElement> collectedElements, TypeElement typeElement) {
        if (collectedElements.add(typeElement)) {
            if (typeElement.asType().getKind() == TypeKind.ERROR) {
                throw new ProcessingErrorException("""
                    Repository type can't be processed:
                      %s

                    Problem:
                      Repository type or one of its parent interfaces is unresolved.

                    Hint:
                      This usually means a parent repository interface is missing from the compilation classpath or failed to compile.

                    Fix:
                      Make sure all repository parent interfaces are available and compile successfully before database annotation processing runs.
                    """.formatted(typeElement), typeElement);
            }
            for (var directlyImplementedInterface : typeElement.getInterfaces()) {
                var interfaceElement = (TypeElement) types.asElement(directlyImplementedInterface);
                collectInterfaces(types, collectedElements, interfaceElement);
            }
        }
    }

    public static ExtensionResult rowMapperBasedResultSetMapper(Types types, Elements elements, ClassName resultSetMapper, String factoryMethod, TypeMirror rowType) {
        var factory = CommonUtils.findMethods(elements.getTypeElement(resultSetMapper.canonicalName()), m -> m.contains(Modifier.STATIC))
            .stream()
            .filter(m -> m.getSimpleName().contentEquals(factoryMethod))
            .findFirst()
            .orElseThrow();
        var tp = (TypeVariable) factory.getTypeParameters().get(0).asType();
        var executableType = (ExecutableType) GenericTypeResolver.resolve(types, Map.of(tp, rowType), factory.asType());
        return ExtensionResult.fromExecutable(factory, executableType);
    }

    public static TypeSpec.Builder mapperBuilder(ClassName mapperName, DbEntity entity, ClassName mapperInterface, TypeName mappedType, Class<?> generator) {
        return TypeSpec.classBuilder(mapperName)
            .addOriginatingElement(entity.typeElement())
            .addAnnotation(AnnotationUtils.generated(generator))
            .addSuperinterface(ParameterizedTypeName.get(mapperInterface, mappedType))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL);
    }

    public static void writeMapper(Filer filer, ClassName mapperName, TypeSpec.Builder type, MethodSpec.Builder constructor, MethodSpec.Builder apply) throws IOException {
        type.addMethod(constructor.build());
        type.addMethod(apply.build());
        JavaFile.builder(mapperName.packageName(), type.build()).build().writeTo(filer);
    }

    public static String operationName(ExecutableElement method) {
        return method.getEnclosingElement().getSimpleName().toString() + "." + method.getSimpleName().toString();
    }

    public record Mapper(@Nullable TypeMirror typeMirror, TypeName typeName, @Nullable String tag, @Nullable Function<CodeBlock, CodeBlock> wrapper) {
        public Mapper(TypeName typeName, @Nullable String tag) {
            this(null, typeName, tag, null);
        }

        public Mapper(TypeMirror typeMirror, TypeName typeName, @Nullable String tag) {
            this(typeMirror, typeName, tag, null);
        }
    }

    public static void addMappers(FieldFactory factory, List<Mapper> mappers) {
        for (var mapper : mappers) {
            if (mapper.typeMirror == null) {
                factory.add(mapper.typeName(), mapper.tag());
            } else {
                var name = factory.add(mapper.typeMirror(), mapper.tag());
                if (mapper.wrapper() != null) {
                    factory.add(mapper.typeName(), mapper.wrapper().apply(CodeBlock.of("$N", name)));
                }
            }
        }
    }

    public static String addMapper(FieldFactory factory, Mapper mapper) {
        if (mapper.typeMirror == null) {
            return factory.add(mapper.typeName(), mapper.tag());
        } else {
            var name = factory.add(mapper.typeMirror(), mapper.tag());
            if (mapper.wrapper() != null) {
                return factory.add(mapper.typeName(), mapper.wrapper().apply(CodeBlock.of("$N", name)));
            } else {
                return name;
            }
        }
    }

    public static List<DbUtils.Mapper> parseParameterMappers(List<QueryParameter> parameters, QueryWithParameters query, Predicate<TypeName> nativeTypePredicate, ClassName parameterColumnMapper) {
        var mappers = new ArrayList<Mapper>();
        for (var parameter : parameters) {
            if (parameter instanceof QueryParameter.ConnectionParameter) {
                continue;
            }
            if (parameter instanceof QueryParameter.BatchParameter bp) {
                parameter = bp.parameter();
            }
            var parameterType = parameter.type();
            var mappings = CommonUtils.parseMapping(parameter.variable());
            var mapping = mappings.getMapping(parameterColumnMapper);
            if (mapping != null) {
                var mapperType = ParameterizedTypeName.get(parameterColumnMapper, TypeName.get(parameterType));
                mappers.add(new DbUtils.Mapper(mapping.mapperClass(), mapperType, mapping.mapperTag(), c -> c));
                continue;
            }
            if (parameter instanceof QueryParameter.SimpleParameter sp) {
                if (!nativeTypePredicate.test(TypeName.get(parameter.type()))) {
                    var mapperType = ParameterizedTypeName.get(parameterColumnMapper, TypeName.get(parameterType));
                    mappers.add(new DbUtils.Mapper(mapperType, null));
                }
                continue;
            }
            if (parameter instanceof QueryParameter.EntityParameter ep) {
                for (var entityField : ep.entity().columns()) {
                    var queryParam = query.find(entityField.queryParameterName(parameter.name()));
                    if (queryParam == null || queryParam.sqlIndexes().isEmpty()) {
                        continue;
                    }
                    var mapperType = ParameterizedTypeName.get(parameterColumnMapper, TypeName.get(entityField.type()).box());
                    var entityTypeName = TypeName.get(entityField.type());
                    var fieldMappings = CommonUtils.parseMapping(entityField.element());
                    var fieldMapping = fieldMappings.getMapping(parameterColumnMapper);
                    if (fieldMapping != null) {
                        mappers.add(new DbUtils.Mapper(fieldMapping.mapperClass(), mapperType, fieldMapping.mapperTag()));
                        continue;
                    }
                    if (!nativeTypePredicate.test(entityTypeName)) {
                        mappers.add(new DbUtils.Mapper(mapperType, null));
                    }
                }

                var queryParam = query.find(parameter.name());
                if (queryParam == null || queryParam.sqlIndexes().isEmpty()) {
                    continue;
                }
                var mapperType = ParameterizedTypeName.get(parameterColumnMapper, TypeName.get(ep.type()).box());
                var fieldMappings = CommonUtils.parseMapping(ep.entity().typeElement());
                var fieldMapping = fieldMappings.getMapping(parameterColumnMapper);
                if (fieldMapping != null) {
                    mappers.add(new DbUtils.Mapper(fieldMapping.mapperClass(), mapperType, fieldMapping.mapperTag()));
                } else {
                    mappers.add(new DbUtils.Mapper(mapperType, null));
                }
            }
        }
        return mappers;
    }

}
