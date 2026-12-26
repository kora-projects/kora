package io.koraframework.database.symbol.processor.model

import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.database.symbol.processor.common.Mapper
import io.koraframework.ksp.common.parseMappingData

object QueryParameterMappers {

    fun parse(
        method: KSFunctionDeclaration,
        parameters: List<QueryParameter>,
        query: QueryWithParameters,
        parameterColumnMapper: ClassName,
        nativeTypePredicate: (KSType) -> Boolean
    ): List<Mapper> {
        val mappers = ArrayList<Mapper>()
        for (p in parameters) {
            var parameter = p
            if (parameter is QueryParameter.ConnectionParameter) {
                continue
            }
            if (parameter is QueryParameter.BatchParameter) {
                parameter = parameter.parameter
            }
            val parameterType = parameter.type
            val mappings = parameter.variable.parseMappingData()
            val mapping = mappings.getMapping(parameterColumnMapper)
            if (mapping != null) {
                val mapperName = parameterMapperName(method, parameter.variable)
                val mapperType = parameterColumnMapper.parameterizedBy(parameterType.toTypeName().copy(false))
                mappers.add(Mapper(mapping, mapperType, mapperName))
                continue
            }
            if (parameter is QueryParameter.SimpleParameter) {
                if (!nativeTypePredicate(parameter.type)) {
                    val mapperName = parameterMapperName(method, parameter.variable)
                    val mapperType = parameterColumnMapper.parameterizedBy(parameterType.toTypeName().copy(false))
                    mappers.add(Mapper(mapperType, mapperName))
                }
                continue
            }
            if (parameter is QueryParameter.EntityParameter) {
                for (entityField in parameter.entity.columns) {
                    val paramName = parameter.name + "." + entityField.sqlParameterName
                    val queryParam = query.find(paramName)
                    if (queryParam == null || queryParam.sqlIndexes.isEmpty()) {
                        continue
                    }
                    val mapperName = parameterMapperName(method, parameter.variable, entityField.property.simpleName.getShortName())
                    val mapperType = parameterColumnMapper.parameterizedBy(entityField.type.toTypeName().copy(false))
                    val fieldMappings = entityField.mapping
                    val fieldMapping = fieldMappings.getMapping(parameterColumnMapper)
                    if (fieldMapping != null) {
                        mappers.add(Mapper(fieldMapping, mapperType, mapperName))
                    } else if (!nativeTypePredicate(entityField.type)) {
                        mappers.add(Mapper(mapperType, mapperName))
                    }
                }

                val queryParam = query.find(parameter.name)
                if (queryParam == null || queryParam.sqlIndexes.isEmpty()) {
                    continue
                }

                val mapperName = parameterMapperName(method, parameter.variable, parameter.name)
                val mapperType = parameterColumnMapper.parameterizedBy(parameter.entity.type.toTypeName().copy(false))
                val fieldMappings = parameter.entity.classDeclaration.parseMappingData()
                val fieldMapping = fieldMappings.getMapping(parameterColumnMapper)
                if (fieldMapping != null) {
                    mappers.add(Mapper(fieldMapping, mapperType, mapperName))
                } else {
                    mappers.add(Mapper(mapperType, mapperName))
                }
            }
        }
        return mappers
    }

    private fun parameterMapperName(method: KSFunctionDeclaration, parameter: KSValueParameter, vararg names: String): String {
        val sb = StringBuilder("_" + method.simpleName.asString() + "_" + parameter.name!!.asString())
        for (name in names) {
            sb.append("_").append(name)
        }
        return sb.append("_parameterMapper").toString()
    }
}
