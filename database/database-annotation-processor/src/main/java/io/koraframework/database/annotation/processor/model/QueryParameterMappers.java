package io.koraframework.database.annotation.processor.model;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.database.annotation.processor.common.DbUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

public final class QueryParameterMappers {

    private QueryParameterMappers() {}

    public static List<DbUtils.Mapper> parse(List<QueryParameter> parameters, QueryWithParameters query, Predicate<TypeName> nativeTypePredicate, ClassName parameterColumnMapper) {
        var mappers = new ArrayList<DbUtils.Mapper>();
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
