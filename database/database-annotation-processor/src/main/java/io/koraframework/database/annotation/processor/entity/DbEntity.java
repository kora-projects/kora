package io.koraframework.database.annotation.processor.entity;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.MethodUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.annotation.processor.common.RecordUtils;
import io.koraframework.annotation.processor.common.TypeUtils;
import io.koraframework.database.annotation.processor.DbUtils;
import io.koraframework.database.annotation.processor.EntityUtils;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class DbEntity {
    private final TypeMirror typeMirror;
    private final TypeElement typeElement;
    private final DtoType entityType;
    private final List<EntityField> entityFields;
    private final List<Column> columns;

    public DbEntity(TypeMirror typeMirror, TypeElement typeElement, DtoType entityType, List<EntityField> entityFields) {
        this.typeMirror = typeMirror;
        this.typeElement = typeElement;
        this.entityType = entityType;
        this.entityFields = entityFields;
        this.columns = entityFields.stream()
            .<Column>flatMap(ef -> {
                if (ef instanceof SimpleEntityField simple) {
                    return Stream.of(new ColumnImpl(simple));
                } else if (ef instanceof EmbeddedEntityField embedded) {
                    return embedded.fields()
                        .stream()
                        .map(ColumnImpl::new);
                } else {
                    var embedded = (EmbeddedCollectionEntityField) ef;
                    return embedded.fields()
                        .stream()
                        .map(f -> new ColumnImpl(embedded, f));
                }
            })
            .toList();
    }

    public List<Column> columns() {
        return this.columns;
    }

    public TypeMirror typeMirror() {
        return this.typeMirror;
    }

    public TypeElement typeElement() {
        return this.typeElement;
    }

    public boolean hasEmbeddedCollection() {
        return this.entityFields.stream().anyMatch(EmbeddedCollectionEntityField.class::isInstance);
    }

    public List<EmbeddedCollectionEntityField> embeddedCollections() {
        return this.entityFields.stream()
            .filter(EmbeddedCollectionEntityField.class::isInstance)
            .map(EmbeddedCollectionEntityField.class::cast)
            .toList();
    }

    public List<Column> rootIdColumns() {
        return this.columns.stream()
            .filter(c -> !(c.entityField() instanceof EmbeddedCollectionEntityField))
            .filter(c -> AnnotationUtils.isAnnotationPresent(c.element(), DbUtils.ID_ANNOTATION))
            .toList();
    }

    public String rootFieldsDescription() {
        return this.entityFields.stream()
            .filter(e -> !(e instanceof EmbeddedCollectionEntityField))
            .map(e -> {
                if (e instanceof SimpleEntityField simple) {
                    return simple.element().getSimpleName() + " (" + simple.typeMirror() + ")";
                }
                var embedded = (EmbeddedEntityField) e;
                return embedded.element().getSimpleName() + " (" + embedded.typeMirror() + ")";
            })
            .collect(Collectors.joining(", "));
    }

    public Element rootErrorElement() {
        var rootField = this.entityFields.stream()
            .filter(e -> !(e instanceof EmbeddedCollectionEntityField))
            .findFirst()
            .orElse(null);
        if (rootField == null) {
            return this.typeElement;
        }
        if (rootField instanceof EmbeddedEntityField embedded && embedded.typeMirror() instanceof DeclaredType declaredType) {
            return declaredType.asElement();
        }
        return rootField.element();
    }

    public CodeBlock buildInstance(String variableName) {
        return switch (entityType) {
            case RECORD -> {
                var b = CodeBlock.builder();
                b.add("$[var $N = new $T(", variableName, TypeName.get(this.typeMirror)).indent().add("\n");
                for (int i = 0; i < this.entityFields.size(); i++) {
                    var entityField = this.entityFields.get(i);
                    if (i > 0) {
                        b.add(",\n");
                    }
                    if (entityField instanceof SimpleEntityField simple) {
                        b.add("$N", simple.element().getSimpleName());
                    } else if (entityField instanceof EmbeddedEntityField embedded) {
                        b.add("$N", embedded.parent().element().getSimpleName());
                    } else if (entityField instanceof EmbeddedCollectionEntityField embedded) {
                        b.add("$N", embedded.parent().element().getSimpleName());
                    }
                }
                yield b.unindent().add("\n);$]\n").build();
            }
            case BEAN -> {
                var b = CodeBlock.builder();
                b.addStatement("var $N = new $T()", variableName, TypeName.get(this.typeMirror));
                for (EntityField entityField : this.entityFields) {
                    if (entityField instanceof SimpleEntityField simple) {
                        var setter = "set" + CommonUtils.capitalize(simple.element().getSimpleName().toString());
                        b.addStatement("$N.$N($N)", variableName, setter, simple.element().getSimpleName());
                    } else if (entityField instanceof EmbeddedEntityField embedded) {
                        var setter = "set" + CommonUtils.capitalize(embedded.element().getSimpleName().toString());
                        b.addStatement("$N.$N($L)", variableName, setter, embedded.buildInstance());
                    } else if (entityField instanceof EmbeddedCollectionEntityField embedded) {
                        var setter = "set" + CommonUtils.capitalize(embedded.element().getSimpleName().toString());
                        b.addStatement("$N.$N($N)", variableName, setter, embedded.parent().element().getSimpleName());
                    }
                }
                yield b.build();
            }
        };
    }

    public CodeBlock buildAggregatedInstance(String variableName, String headVariableName, CodeBlock collection) {
        return switch (entityType) {
            case RECORD -> {
                var b = CodeBlock.builder();
                b.add("$[var $N = new $T(", variableName, TypeName.get(this.typeMirror)).indent().add("\n");
                for (int i = 0; i < this.entityFields.size(); i++) {
                    var entityField = this.entityFields.get(i);
                    if (i > 0) {
                        b.add(",\n");
                    }
                    if (entityField instanceof EmbeddedCollectionEntityField) {
                        b.add(collection);
                    } else {
                        b.add("$N.$N()", headVariableName, entityField.accessor());
                    }
                }
                yield b.unindent().add("\n);$]\n").build();
            }
            case BEAN -> {
                var b = CodeBlock.builder();
                for (EntityField entityField : this.entityFields) {
                    if (entityField instanceof EmbeddedCollectionEntityField embedded) {
                        var setter = "set" + CommonUtils.capitalize(embedded.element().getSimpleName().toString());
                        b.addStatement("$N.$N($L)", headVariableName, setter, collection);
                    }
                }
                b.addStatement("var $N = $N", variableName, headVariableName);
                yield b.build();
            }
        };
    }

    public CodeBlock buildEmbeddedFields() {
        var b = CodeBlock.builder();
        for (var entityField : this.entityFields) {
            if (entityField instanceof EmbeddedEntityField embedded) {
                b.addStatement("$T $N", embedded.typeMirror(), embedded.parent.element().getSimpleName());
                if (CommonUtils.isNullable(embedded.parent().element())) {
                    b.add("if (");
                    for (int j = 0; j < embedded.fields().size(); j++) {
                        var field = embedded.fields().get(j);
                        if (j > 0) {
                            b.add(" && ");
                        }
                        b.add("$N == null", field.variableName());
                    }
                    b.add(") {$>\n");
                    b.add("$N = null;$<\n} else {$>\n", embedded.parent().element().getSimpleName());
                    for (int j = 0; j < embedded.fields().size(); j++) {
                        var field = embedded.fields().get(j);
                        if (!CommonUtils.isNullable(field.element())) {
                            b.beginControlFlow("if ($N == null)", field.variableName())
                                .addStatement("throw new $T($S)", NullPointerException.class, "Field %s is not nullable, but column %s is null".formatted(field.element().getSimpleName(), field.columnName()))
                                .endControlFlow();
                        }
                    }
                }
                b.add("$N = $L;", embedded.parent().element().getSimpleName(), embedded.buildInstance());
                if (CommonUtils.isNullable(embedded.parent().element())) {
                    b.add("$<\n}\n");
                } else {
                    b.add("\n");
                }
            } else if (entityField instanceof EmbeddedCollectionEntityField embedded) {
                var collectionName = embedded.parent().element().getSimpleName();
                b.addStatement("var $N = new $T<$T>()", collectionName, embedded.implementation(), TypeName.get(embedded.elementTypeMirror()));
                b.add("if (");
                for (int j = 0; j < embedded.fields().size(); j++) {
                    var field = embedded.fields().get(j);
                    if (j > 0) {
                        b.add(" && ");
                    }
                    b.add("$N == null", field.variableName());
                }
                b.add(") {$>\n");
                b.add("// no joined rows for collection\n");
                b.add("$<\n} else {$>\n");
                for (int j = 0; j < embedded.fields().size(); j++) {
                    var field = embedded.fields().get(j);
                    if (!field.nullable()) {
                        b.beginControlFlow("if ($N == null)", field.variableName())
                            .addStatement("throw new $T($S)", NullPointerException.class, "Field %s is not nullable, but column %s is null".formatted(field.element().getSimpleName(), field.columnName()))
                            .endControlFlow();
                    }
                }
                b.addStatement("$N.add($L)", collectionName, embedded.buildElementInstance());
                b.add("$<\n}\n");
            }
        }

        return b.build();
    }

    public interface Column {
        VariableElement element();

        TypeMirror type();

        String queryParameterName(String variableName);

        String variableName();

        String columnName();

        String[] names();

        boolean isNullable();

        String accessor();

        EntityField entityField();
    }

    private record ColumnImpl(VariableElement element, TypeMirror type, String sqlParameterName, String variableName, String columnName, String[] names, boolean isNullable,
                              String accessor, EntityField entityField) implements Column {
        public ColumnImpl(SimpleEntityField simple) {
            this(
                simple.element,
                simple.typeMirror,
                simple.element.getSimpleName().toString(),
                simple.element.getSimpleName().toString(),
                simple.columnName(),
                new String[]{simple.element.getSimpleName().toString()},
                simple.nullable,
                simple.accessor(),
                simple
            );
        }

        public ColumnImpl(EmbeddedEntityField.Field f) {
            this(
                f.element(),
                f.typeMirror(),
                f.parent().element.getSimpleName() + "." + f.element.getSimpleName(),
                f.variableName(),
                f.columnName(),
                new String[]{f.parent.element.getSimpleName().toString(), f.element.getSimpleName().toString()},
                f.nullable,
                f.parent.accessor() + "()." + f.element.getSimpleName().toString(), // todo,
                f.parent
            );
        }

        public ColumnImpl(EmbeddedCollectionEntityField embedded, EmbeddedCollectionEntityField.Field f) {
            this(
                f.element(),
                f.typeMirror(),
                f.parent().element.getSimpleName() + "." + f.element.getSimpleName(),
                f.variableName(),
                f.columnName(),
                new String[]{f.parent.element.getSimpleName().toString(), f.element.getSimpleName().toString()},
                f.nullable,
                f.parent.accessor() + "()." + f.element.getSimpleName().toString(),
                embedded
            );
        }

        @Override
        public String queryParameterName(String variableName) {
            return variableName + "." + this.sqlParameterName;
        }
    }


    private enum DtoType {
        RECORD, BEAN
    }

    public sealed interface EntityField {

        String accessor();

        VariableElement element();

        TypeMirror typeMirror();
    }

    public record SimpleEntityField(VariableElement element, TypeMirror typeMirror, String columnName, DtoType entityType, boolean nullable) implements EntityField {
        public String accessor() {
            return switch (entityType) {
                case RECORD -> this.element.getSimpleName().toString();
                case BEAN -> "get" + CommonUtils.capitalize(this.element.getSimpleName().toString());
            };
        }
    }

    public record EmbeddedEntityField(EntityField parent, TypeMirror typeMirror, VariableElement element, List<Field> fields) implements EntityField {

        @Override
        public String accessor() {
            return parent.accessor();
        }

        public CodeBlock buildInstance() {
            var eb = CodeBlock.builder();
            eb.add("new $T(", TypeName.get(this.typeMirror())).indent().add("\n");
            for (int j = 0; j < this.fields().size(); j++) {
                var field = this.fields().get(j);
                if (j > 0) {
                    eb.add(",\n");
                }
                eb.add("$N", field.variableName());
            }
            eb.unindent().add("\n)");
            return eb.build();
        }

        private record Field(SimpleEntityField parent, VariableElement element, TypeMirror typeMirror, String columnName, DtoType entityType, boolean nullable) {
            public String variableName() {
                return parent.element.getSimpleName() + "_" + element.getSimpleName().toString();
            }
        }
    }

    public record EmbeddedCollectionEntityField(SimpleEntityField parent, TypeMirror typeMirror, TypeMirror elementTypeMirror, boolean comparableElements, VariableElement element, List<Field> fields) implements EntityField {

        @Override
        public String accessor() {
            return parent.accessor();
        }

        public CodeBlock buildElementInstance() {
            var eb = CodeBlock.builder();
            eb.add("new $T(", TypeName.get(this.elementTypeMirror())).indent().add("\n");
            for (int j = 0; j < this.fields().size(); j++) {
                var field = this.fields().get(j);
                if (j > 0) {
                    eb.add(",\n");
                }
                eb.add("$N", field.variableName());
            }
            eb.unindent().add("\n)");
            return eb.build();
        }

        public ClassName implementation() {
            var type = (DeclaredType) this.typeMirror;
            var sorted = TypeUtils.findSupertype(type, ClassName.get(SortedSet.class)) != null;
            if (sorted && !this.comparableElements) {
                throw new ProcessingErrorException(embeddedSortedCollectionElementTypeError(this.element, this.elementTypeMirror), this.element);
            }
            var collection = ClassName.get((TypeElement) type.asElement());
            return switch (collection.canonicalName()) {
                case "java.util.Collection", "java.util.List" -> ClassName.get(ArrayList.class);
                case "java.util.Set" -> ClassName.get(LinkedHashSet.class);
                case "java.util.SortedSet" -> ClassName.get(TreeSet.class);
                case "java.util.Queue", "java.util.Deque" -> ClassName.get(ArrayDeque.class);
                default -> collection;
            };
        }

        public String recordAccessor() {
            return this.parent.accessor() + "()";
        }

        public record Field(SimpleEntityField parent, VariableElement element, TypeMirror typeMirror, String columnName, DtoType entityType, boolean nullable) {
            public String variableName() {
                return parent.element.getSimpleName() + "_" + element.getSimpleName().toString();
            }
        }
    }


    public static DbEntity parseEntity(Types types, TypeMirror typeMirror) {
        var typeElement = (TypeElement) types.asElement(typeMirror);
        if (typeElement == null) {
            return null;
        }
        if (isRecord(typeElement)) {
            return parseRecordEntity(types, typeElement);
        }
        var javaBeanEntity = parseJavaBean(types, typeMirror, typeElement);
        if (javaBeanEntity != null) {
            return javaBeanEntity;
        }
        return null;
    }

    private static DbEntity parseRecordEntity(Types types, TypeElement typeElement) {
        var nameConverter = CommonUtils.getNameConverter(typeElement);
        var fields = typeElement.getEnclosedElements().stream()
            .filter(e -> e.getKind() == ElementKind.FIELD)
            .filter(DbEntity::isNotStaticField)
            .<EntityField>map(e -> {
                var fieldElement = (VariableElement) e;
                var fieldType = fieldElement.asType();
                var columnName = EntityUtils.parseColumnName(fieldElement, nameConverter);
                var isNullableField = isNullableRecordField(fieldElement, typeElement);
                var field = new SimpleEntityField(fieldElement, fieldType, columnName, DtoType.RECORD, isNullableField);
                var embedded = AnnotationUtils.findAnnotation(fieldElement, DbUtils.EMBEDDED_ANNOTATION);
                if (embedded == null) {
                    return field;
                }
                var prefix = Objects.requireNonNullElse(AnnotationUtils.parseAnnotationValueWithoutDefault(embedded, "value"), "");
                if (CommonUtils.isCollection(fieldType)) {
                    var elementType = MethodUtils.getGenericType(fieldType)
                        .orElseThrow(() -> new ProcessingErrorException(embeddedCollectionElementTypeError(fieldElement), fieldElement));
                    var entity = parseEntity(types, elementType);
                    if (entity == null) {
                        throw new ProcessingErrorException(embeddedCollectionEntityTypeError(fieldElement, elementType), fieldElement);
                    }
                    var embeddedFields = new ArrayList<EmbeddedCollectionEntityField.Field>();
                    for (var entityField : entity.entityFields) {
                        boolean isNullableEmbedded = isNullableRecordField(entityField.element(), entity.typeElement);
                        String prefixEmbedded = prefix + ((SimpleEntityField) entityField).columnName();
                        embeddedFields.add(new EmbeddedCollectionEntityField.Field(
                            field, entityField.element(), entityField.typeMirror(), prefixEmbedded, DtoType.RECORD, isNullableEmbedded
                        ));
                    }
                    return new EmbeddedCollectionEntityField(field, fieldType, elementType, isComparableWithItself(types, elementType), fieldElement, embeddedFields);
                }
                var entity = parseEntity(types, fieldType);
                if (entity == null) {
                    throw new ProcessingErrorException(embeddedEntityTypeError(fieldElement, fieldType), fieldElement);
                }
                var embeddedFields = new ArrayList<EmbeddedEntityField.Field>();
                for (var entityField : entity.entityFields) {
                    boolean isNullableEmbedded = isNullableField || isNullableRecordField(entityField.element(), entity.typeElement);
                    String prefixEmbedded = prefix + ((SimpleEntityField) entityField).columnName();
                    embeddedFields.add(new EmbeddedEntityField.Field(
                        field, entityField.element(), entityField.typeMirror(), prefixEmbedded, DtoType.RECORD, isNullableEmbedded
                    ));
                }
                return new EmbeddedEntityField(
                    field, fieldType, fieldElement, embeddedFields
                );
            })
            .toList();
        return new DbEntity(typeElement.asType(), typeElement, DtoType.RECORD, fields);
    }

    private static boolean isComparableWithItself(Types types, TypeMirror type) {
        var comparable = TypeUtils.findSupertype((DeclaredType) type, ClassName.get(Comparable.class));
        return comparable != null
            && types.isAssignable(type, types.getDeclaredType((TypeElement) comparable.asElement(), types.getWildcardType(null, type)));
    }

    private static boolean isNullableRecordField(VariableElement field, TypeElement type) {
        var nullable = CommonUtils.isNullable(field);
        if (nullable) {
            return true;
        }
        var constructor = RecordUtils.findCanonicalConstructor(type);
        for (var param : constructor.getParameters()) {
            if (param.getSimpleName().contentEquals(field.getSimpleName())) {
                return CommonUtils.isNullable(param);
            }
        }
        throw new IllegalStateException("Kora internal error: record component has no matching canonical constructor parameter: " + type.getQualifiedName() + "." + field.getSimpleName());
    }

    private static boolean isRecord(TypeElement typeElement) {
        var superclass = typeElement.getSuperclass();
        if (superclass == null) {
            return false;
        }
        return superclass.toString().equals(Record.class.getCanonicalName());
    }

    @Nullable
    private static DbEntity parseJavaBean(Types types, TypeMirror typeMirror, TypeElement typeElement) {
        var nameConverter = CommonUtils.getNameConverter(typeElement);
        var methods = typeElement.getEnclosedElements()
            .stream()
            .filter(e -> e.getKind() == ElementKind.METHOD && e.getModifiers().contains(Modifier.PUBLIC))
            .map(ExecutableElement.class::cast)
            .collect(Collectors.toMap(e -> e.getSimpleName().toString(), Function.identity(), (e1, e2) -> e1));

        var fields = typeElement.getEnclosedElements()
            .stream()
            .filter(e -> e.getKind() == ElementKind.FIELD)
            .filter(DbEntity::isNotStaticField)
            .map(VariableElement.class::cast)
            .<DbEntity.EntityField>mapMulti((fieldElement, sink) -> {
                var fieldType = fieldElement.asType();
                var fieldName = fieldElement.getSimpleName().toString();
                var getterName = "get" + CommonUtils.capitalize(fieldName);
                var setterName = "set" + CommonUtils.capitalize(fieldName);
                var getter = methods.get(getterName);
                var setter = methods.get(setterName);
                if (getter == null || setter == null) {
                    return;
                }
                if (!getter.getParameters().isEmpty()) {
                    return;
                }
                if (setter.getParameters().size() != 1 || setter.getReturnType().getKind() != TypeKind.VOID) {
                    return;
                }
                if (!types.isSameType(getter.getReturnType(), fieldType)) {
                    return;
                }
                if (!types.isSameType(setter.getParameters().get(0).asType(), fieldType)) {
                    return;
                }
                var columnName = EntityUtils.parseColumnName(fieldElement, nameConverter);
                boolean isNullableField = isNullableBeanField(fieldElement, setter);

                SimpleEntityField simpleField = new SimpleEntityField(fieldElement, fieldType, columnName, DtoType.BEAN, isNullableField);
                var embedded = AnnotationUtils.findAnnotation(fieldElement, DbUtils.EMBEDDED_ANNOTATION);
                if (embedded == null) {
                    sink.accept(simpleField);
                } else {
                    var prefix = Objects.requireNonNullElse(AnnotationUtils.parseAnnotationValueWithoutDefault(embedded, "value"), "");
                    if (CommonUtils.isCollection(fieldType)) {
                        var elementType = MethodUtils.getGenericType(fieldType)
                            .orElseThrow(() -> new ProcessingErrorException(embeddedCollectionElementTypeError(fieldElement), fieldElement));
                        var entity = parseEntity(types, elementType);
                        if (entity == null) {
                            throw new ProcessingErrorException(embeddedCollectionEntityTypeError(fieldElement, elementType), fieldElement);
                        }
                        var embeddedFields = new ArrayList<EmbeddedCollectionEntityField.Field>();
                        for (var entityField : entity.entityFields) {
                            boolean isNullableEmbedded = isNullableRecordField(entityField.element(), entity.typeElement);
                            String prefixEmbedded = prefix + ((SimpleEntityField) entityField).columnName();
                            embeddedFields.add(new EmbeddedCollectionEntityField.Field(
                                simpleField, entityField.element(), entityField.typeMirror(), prefixEmbedded, DtoType.RECORD, isNullableEmbedded
                            ));
                        }
                        sink.accept(new EmbeddedCollectionEntityField(simpleField, fieldType, elementType, isComparableWithItself(types, elementType), fieldElement, embeddedFields));
                        return;
                    }
                    var entity = parseEntity(types, fieldType);
                    if (entity == null) {
                        throw new ProcessingErrorException(embeddedEntityTypeError(fieldElement, fieldType), fieldElement);
                    }
                    var embeddedFields = new ArrayList<EmbeddedEntityField.Field>();
                    for (var entityField : entity.entityFields) {
                        boolean isNullableEmbedded = isNullableField || isNullableRecordField(entityField.element(), entity.typeElement);
                        String prefixEmbedded = prefix + ((SimpleEntityField) entityField).columnName();
                        embeddedFields.add(new EmbeddedEntityField.Field(
                            simpleField, entityField.element(), entityField.typeMirror(), prefixEmbedded, DtoType.RECORD, isNullableEmbedded
                        ));
                    }
                    EmbeddedEntityField embeddedField = new EmbeddedEntityField(simpleField, fieldType, fieldElement, embeddedFields);
                    sink.accept(embeddedField);
                }
            })
            .toList();
        if (fields.isEmpty()) {
            return null;
        }
        return new DbEntity(typeMirror, typeElement, DtoType.BEAN, fields);
    }

    private static boolean isNullableBeanField(VariableElement field, ExecutableElement method) {
        var nullable = CommonUtils.isNullable(field);
        if (nullable) {
            return true;
        }

        return method.getParameters().stream()
            .findFirst()
            .map(CommonUtils::isNullable)
            .orElse(false);
    }

    private static boolean isNotStaticField(Element element) {
        return !element.getModifiers().contains(Modifier.STATIC);
    }

    private static String embeddedCollectionElementTypeError(VariableElement field) {
        return """
            Invalid database entity `@Embedded` collection field: `%s`.

            The collection field must declare an element type so Kora can expand its columns.
            Example: `List<Address> addresses`; raw `List` is not supported.

            Fix: add a concrete entity element type to the collection.
            """.formatted(field.getSimpleName());
    }

    private static String embeddedCollectionEntityTypeError(VariableElement field, TypeMirror elementType) {
        return """
            Invalid database entity `@Embedded` collection field: `%s`.

            Collection element type `%s` cannot be parsed as a database entity.
            Embedded collection elements must be records or JavaBeans with readable/writable fields.

            Fix: use an entity-like element type, or remove `@Embedded` from this collection field.
            """.formatted(field.getSimpleName(), elementType);
    }

    private static String embeddedSortedCollectionElementTypeError(VariableElement field, TypeMirror elementType) {
        return """
            Invalid database entity `@Embedded` collection field: `%s`.

            A sorted collection compares its elements with each other, but element type `%s` does not implement `Comparable` of itself.

            Fix: implement `Comparable` of the same type in the element type, or use a collection without sorting, for example `Set`.
            """.formatted(field.getSimpleName(), elementType);
    }

    private static String embeddedEntityTypeError(VariableElement field, TypeMirror fieldType) {
        return """
            Invalid database entity `@Embedded` field: `%s`.

            Field type `%s` cannot be parsed as a database entity.
            Embedded fields must be records or JavaBeans with readable/writable fields.

            Fix: use an entity-like field type, or remove `@Embedded` from this field.
            """.formatted(field.getSimpleName(), fieldType);
    }

}
