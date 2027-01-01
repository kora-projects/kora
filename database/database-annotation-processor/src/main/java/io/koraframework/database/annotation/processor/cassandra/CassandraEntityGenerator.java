package io.koraframework.database.annotation.processor.cassandra;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.NameUtils;
import io.koraframework.database.annotation.processor.DbEntityReadHelper;
import io.koraframework.database.annotation.processor.cassandra.extension.CassandraTypesExtension;
import io.koraframework.database.annotation.processor.entity.DbEntity;

import javax.annotation.processing.Filer;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static io.koraframework.database.annotation.processor.cassandra.CassandraTypes.RESULT_SET;

public class CassandraEntityGenerator {
    private final Elements elements;
    private final Filer filer;
    private final DbEntityReadHelper rowMapperGenerator;

    public CassandraEntityGenerator(Types types, Elements elements, Filer filer) {
        this.elements = elements;
        this.filer = filer;
        this.rowMapperGenerator = new DbEntityReadHelper(
            CassandraTypes.RESULT_COLUMN_MAPPER,
            types,
            fd -> CodeBlock.of("$L.apply(_row, _idx_$L)", fd.mapperFieldName(), fd.fieldName()),
            fd -> {
                var nativeType = CassandraNativeTypes.findNativeType(TypeName.get(fd.type()));
                if (nativeType != null) {
                    return nativeType.extract("_row", CodeBlock.of("_idx_$L", fd.fieldName()));
                } else {
                    return null;
                }
            },
            (fd, checkWasNull) -> CodeBlock.builder()
                .beginControlFlow("if (_row.isNull(_idx_$L))", fd.fieldName())
                .add(fd.nullable()
                    ? CodeBlock.of("$N = null;\n", fd.fieldName())
                    : CodeBlock.of("throw new $T($S);\n", NullPointerException.class, "Result field %s is not nullable but row %s has null".formatted(fd.fieldName(), fd.columnName()))
                )
                .endControlFlow()
                .build()
        );
    }

    public void generateRowMapper(DbEntity entity) throws IOException {
        var mapperName = rowMapperName(entity.typeElement());

        var type = mapperBuilder(mapperName, entity, CassandraTypes.ROW_MAPPER, TypeName.get(entity.typeMirror()));
        var constructor = MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC);

        var apply = applyBuilder(TypeName.get(entity.typeMirror()))
            .addParameter(CassandraTypes.ROW, "_row");
        var read = this.rowMapperGenerator.readEntity("_result", entity);
        read.enrich(type, constructor);
        for (var field : entity.columns()) {
            apply.addCode("var _idx_$L = _row.firstIndexOf($S);\n", field.variableName(), field.columnName());
        }
        apply.addCode(read.block());
        apply.addCode("return _result;\n");

        this.writeMapper(mapperName, type, constructor, apply);
    }

    public void generateResultSetMapper(DbEntity entity) throws IOException {
        var rowTypeElement = entity.typeElement();
        var mapperName = this.resultSetMapperName(rowTypeElement);
        var rowTypeName = TypeName.get(entity.typeMirror());

        var type = mapperBuilder(mapperName, entity, CassandraTypes.RESULT_SET_MAPPER, rowTypeName);
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        var apply = applyBuilder(rowTypeName.annotated(CommonClassNames.nullableAnnotation))
            .addParameter(RESULT_SET, "_rs");
        apply.addStatement("var _it = _rs.iterator()");
        apply.beginControlFlow("if (!_it.hasNext())");
        apply.addStatement("return null");
        apply.endControlFlow();
        for (var field : entity.columns()) {
            apply.addCode("var _idx_$L = _rs.getColumnDefinitions().firstIndexOf($S);\n", field.variableName(), field.columnName());
        }
        apply.addStatement("var _row = _it.next()");
        var read = this.rowMapperGenerator.readEntity("_result", entity);
        read.enrich(type, constructor);
        apply.addCode(read.block());
        // TODO in 2.0 we should check next and throw exception if result set has more then one result
        apply.addCode("return _result;\n");

        this.writeMapper(mapperName, type, constructor, apply);
    }

    public void generateListResultSetMapper(DbEntity entity) throws IOException {
        var rowTypeElement = entity.typeElement();
        var mapperName = this.listResultSetMapperName(rowTypeElement);
        var listType = ParameterizedTypeName.get(ClassName.get(List.class), TypeName.get(entity.typeMirror()));

        var type = mapperBuilder(mapperName, entity, CassandraTypes.RESULT_SET_MAPPER, listType);
        var constructor = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        var apply = applyBuilder(listType)
            .addParameter(RESULT_SET, "_rs");
        var read = this.rowMapperGenerator.readEntity("_rowValue", entity);
        read.enrich(type, constructor);
        for (var field : entity.columns()) {
            apply.addCode("var _idx_$L = _rs.getColumnDefinitions().firstIndexOf($S);\n", field.variableName(), field.columnName());
        }
        apply.addCode("var _result = new $T<$T>(_rs.getAvailableWithoutFetching());\n", ArrayList.class, entity.typeMirror());
        apply.beginControlFlow("for (var _row : _rs)");
        apply.addCode(read.block());
        apply.addCode("_result.add(_rowValue);\n");
        apply.endControlFlow();
        apply.addCode("return _result;\n");

        this.writeMapper(mapperName, type, constructor, apply);
    }

    private static TypeSpec.Builder mapperBuilder(ClassName mapperName, DbEntity entity, ClassName mapperInterface, TypeName mappedType) {
        return TypeSpec.classBuilder(mapperName)
            .addOriginatingElement(entity.typeElement())
            .addAnnotation(AnnotationUtils.generated(CassandraTypesExtension.class))
            .addSuperinterface(ParameterizedTypeName.get(mapperInterface, mappedType))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL);
    }

    private static MethodSpec.Builder applyBuilder(TypeName returnType) {
        return MethodSpec.methodBuilder("apply")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .returns(returnType);
    }

    private void writeMapper(ClassName mapperName, TypeSpec.Builder type, MethodSpec.Builder constructor, MethodSpec.Builder apply) throws IOException {
        type.addMethod(constructor.build());
        type.addMethod(apply.build());
        JavaFile.builder(mapperName.packageName(), type.build()).build().writeTo(this.filer);
    }

    public ClassName rowMapperName(Element rowTypeElement) {
        var packageElement = this.elements.getPackageOf(rowTypeElement);
        return ClassName.get(packageElement.getQualifiedName().toString(), NameUtils.generatedType(rowTypeElement, CassandraTypes.ROW_MAPPER));
    }

    public ClassName resultSetMapperName(Element rowTypeElement) {
        var packageElement = this.elements.getPackageOf(rowTypeElement);
        return ClassName.get(packageElement.getQualifiedName().toString(), NameUtils.generatedType(rowTypeElement, CassandraTypes.RESULT_SET_MAPPER));
    }

    public ClassName listResultSetMapperName(Element rowTypeElement) {
        var packageElement = this.elements.getPackageOf(rowTypeElement);
        return ClassName.get(packageElement.getQualifiedName().toString(), NameUtils.generatedType(rowTypeElement, "ListCassandraResultSetMapper"));
    }
}
