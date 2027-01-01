package io.koraframework.database.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.database.annotation.processor.entity.DbEntity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

public final class EmbeddedCollectionAggregator {
    private final String databaseName;
    private final ClassName resultSetMapper;

    public EmbeddedCollectionAggregator(String databaseName, ClassName resultSetMapper) {
        this.databaseName = databaseName;
        this.resultSetMapper = resultSetMapper;
    }

    public CodeBlock aggregateRows(DbEntity entity, String loopStart, CodeBlock readRow, String rowName, String loopEnd) {
        var collections = entity.embeddedCollections();
        if (collections.size() > 1) {
            throw new ProcessingErrorException(this.embeddedCollectionCountError(entity, collections.size()), collections.get(1).element());
        }
        var rootIdColumns = entity.rootIdColumns();
        if (rootIdColumns.isEmpty()) {
            throw new ProcessingErrorException(this.missingRootIdError(entity), entity.rootErrorElement());
        }
        var collection = collections.get(0);
        var collectionName = collection.parent().element().getSimpleName();
        var keyType = rootIdColumns.size() == 1
            ? TypeName.get(rootIdColumns.get(0).type()).box()
            : ParameterizedTypeName.get(ClassName.get(List.class), TypeName.get(Object.class));

        return CodeBlock.builder()
            .add("var _heads = new $T<$T>();\n", ArrayList.class, entity.typeMirror())
            .add("var _children = new $T<$T, $T<$T>>();\n", LinkedHashMap.class, keyType, ArrayList.class, collection.elementTypeMirror())
            .add(loopStart + "$>\n")
            .add(readRow)
            .add("$T _key = $L;\n", keyType, rootKey(rootIdColumns))
            .add("var _existing = _children.get(_key);\n")
            .add("if (_existing == null) {$>\n")
            .add("_heads.add($N);\n", rowName)
            .add("_children.put(_key, $N);\n", collectionName)
            .add("$<\n} else {$>\n")
            .add("_existing.addAll($N);\n", collectionName)
            .add("$<\n}\n")
            .add("$<\n" + loopEnd + "\n")
            .add("var _result = new $T<$T>(_heads.size());\n", ArrayList.class, entity.typeMirror())
            .add("var _headChildren = _children.values().iterator();\n")
            .add("for (var _head : _heads) {$>\n")
            .add(entity.buildAggregatedInstance("_aggregated", "_head", CodeBlock.of("_headChildren.next()")))
            .add("_result.add(_aggregated);\n")
            .add("$<\n}\n")
            .build();
    }

    private static CodeBlock rootKey(List<DbEntity.Column> rootIdColumns) {
        if (rootIdColumns.size() == 1) {
            return CodeBlock.of("$N", rootIdColumns.get(0).variableName());
        }
        var nullableKey = rootIdColumns.stream().anyMatch(c -> c.isNullable() || CommonUtils.isNullable(c.entityField().element()));
        var parts = rootIdColumns.stream().map(c -> CodeBlock.of("$N", c.variableName())).collect(CodeBlock.joining(", "));
        return nullableKey
            ? CodeBlock.of("$T.asList($L)", Arrays.class, parts)
            : CodeBlock.of("$T.of($L)", List.class, parts);
    }

    private String embeddedCollectionCountError(DbEntity entity, int collectionCount) {
        return """
            Invalid %s one-to-many entity mapper for `%s`.

            `%s<List<%s>>` supports exactly one `@Embedded` collection field, but found %d.
            Multiple collection joins cannot be safely aggregated into a single result shape.

            Fix: keep one `@Embedded` collection in this entity, split the query into separate repository methods, or map the result manually with a custom mapper.
            """.formatted(this.databaseName, entity.typeElement(), this.resultSetMapper.simpleName(), entity.typeElement().getSimpleName(), collectionCount);
    }

    private String missingRootIdError(DbEntity entity) {
        return """
            Invalid %s one-to-many entity mapper for `%s`.

            The root entity must have an `@Id` column outside the embedded collection.
            Root fields: %s

            Fix: add `@Id` to one of the root fields, or to a field inside an embedded root object.
            Do not put the only `@Id` on the `@Embedded` collection element.
            """.formatted(this.databaseName, entity.typeElement(), entity.rootFieldsDescription());
    }
}
