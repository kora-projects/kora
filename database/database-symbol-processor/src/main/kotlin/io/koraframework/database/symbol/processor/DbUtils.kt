package io.koraframework.database.symbol.processor

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.getFunctionDeclarationsByName
import com.google.devtools.ksp.isOpen
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Variance
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.database.symbol.processor.model.QueryParameter
import io.koraframework.kora.app.ksp.extension.ExtensionResult
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.CommonAopUtils.overridingKeepAop
import io.koraframework.ksp.common.FieldFactory
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.parametrized
import io.koraframework.ksp.common.MappingData
import io.koraframework.ksp.common.TagUtils.addTag
import io.koraframework.ksp.common.TagUtils.toTagAnnotation
import io.koraframework.ksp.common.parseMappingData

object DbUtils {

    val queryContext = ClassName("io.koraframework.database.common", "QueryContext")
    val repositoryAnnotation = ClassName("io.koraframework.database.common.annotation", "Repository")
    val columnAnnotation = ClassName("io.koraframework.database.common.annotation", "Column")
    val entityConstructorAnnotation = ClassName("io.koraframework.database.common.annotation", "EntityConstructor")
    val queryAnnotation = ClassName("io.koraframework.database.common.annotation", "Query")
    val idAnnotation = ClassName("io.koraframework.database.common.annotation", "Id")
    val tableAnnotation = ClassName("io.koraframework.database.common.annotation", "Table")
    val batchAnnotation = ClassName("io.koraframework.database.common.annotation", "Batch")
    val embeddedAnnotation = ClassName("io.koraframework.database.common.annotation", "Embedded")
    val updateCount = ClassName("io.koraframework.database.common", "UpdateCount")


    fun KSFunctionDeclaration.operationName() = this.parentDeclaration?.simpleName?.asString() + "." + this.simpleName.asString()

    internal fun TypeSpec.Builder.addQueryContext(query: QueryWithParameters, methodNumber: Int, method: KSFunctionDeclaration): String {
        val sql = query.parameters
            .flatMap { it.queryIndexes }
            .sortedByDescending { it.start }
            .fold(query.rawQuery) { sql, index -> sql.replaceRange(index.start, index.end, "?") }
        val queryContextFieldName = "_queryContext_$methodNumber"
        addProperty(
            PropertySpec.builder(queryContextFieldName, queryContext, KModifier.PRIVATE)
                .initializer(
                    """
                    %T(
                      %S,
                      %S,
                      %S
                    )
                    """.trimIndent(), queryContext, query.rawQuery, sql, method.operationName()
                )
                .build()
        )
        return queryContextFieldName
    }

    fun FieldFactory.addMapper(mapper: Mapper): String {
        if (mapper.mapperType == null) {
            return add(mapper.fieldTypeName, mapper.tag)
        } else {
            val name = add(mapper.mapperType, mapper.tag)
            if (mapper.wrapper == null) {
                return name
            }
            return add(mapper.fieldTypeName, mapper.wrapper.invoke(CodeBlock.of("%N", name)))
        }
    }

    fun addMappers(type: TypeSpec.Builder, constructor: FunSpec.Builder, mappers: List<Mapper>) {
        var companion = type.typeSpecs.asSequence().filter { it.isCompanion }.firstOrNull()?.toBuilder()
        for (mapper in mappers) {
            if (mapper.mapperType == null) {
                type.addProperty(mapper.fieldName, mapper.fieldTypeName, KModifier.PRIVATE)
                constructor.addParameter(
                    ParameterSpec.builder(mapper.fieldName, mapper.fieldTypeName)
                        .addTag(mapper.tag)
                        .build()
                )
                constructor.addCode("this.`%L` = `%L`;\n", mapper.fieldName, mapper.fieldName)
            } else if (hasDefaultConstructor(mapper.mapperType)) {
                if (companion == null) {
                    companion = TypeSpec.companionObjectBuilder(null)
                        .generated(RepositorySymbolProcessor::class)
                }
                if (mapper.wrapper == null) {
                    val property = PropertySpec.builder(mapper.fieldName, mapper.mapperType.toTypeName(), KModifier.PRIVATE)
                    companion.addProperty(property.initializer("%T()", (mapper.mapperType.declaration as KSClassDeclaration).toClassName()).build())
                } else {
                    val property = PropertySpec.builder(mapper.fieldName, mapper.fieldTypeName, KModifier.PRIVATE)
                    companion.addProperty(property.initializer(mapper.wrapper.invoke(CodeBlock.of("%T()", mapper.mapperType.toTypeName()))).build())
                }
            } else {
                val mapperType = mapper.mapperType.toTypeName()
                constructor.addParameter(mapper.fieldName, mapperType)
                if (mapper.wrapper != null) {
                    type.addProperty(mapper.fieldName, mapper.fieldTypeName, KModifier.PRIVATE)
                    constructor.addCode("this.%N = %L\n", mapper.fieldName, mapper.wrapper.invoke(CodeBlock.of("%N", mapper.fieldName)))
                } else {
                    type.addProperty(mapper.fieldName, mapperType, KModifier.PRIVATE)
                    constructor.addCode("this.%N = %N\n", mapper.fieldName, mapper.fieldName)
                }
            }
        }
        if (companion != null) {
            type.typeSpecs.removeIf { it.isCompanion }
            type.addType(companion.build())
        }
    }

    fun KSClassDeclaration.parseExecutorTag(): AnnotationSpec? {
        val repository = this.findAnnotation(repositoryAnnotation)!!
        val executorTag = repository.findValueNoDefault<KSType>("executorTag")
        if (executorTag == null) {
            return null
        }
        return executorTag.toTypeName().toTagAnnotation()
    }

    fun KSClassDeclaration.findQueryMethods() = this.getAllFunctions()
        .filter { it.isAbstract }
        .filter { it.findAnnotation(queryAnnotation) != null }

    fun parseParameterMappers(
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


    internal fun findGenericArgument(type: KSType, targetName: String): KSType? {
        val declaration = type.declaration as? KSClassDeclaration ?: return null
        val index = declaration.typeParameters.indexOfFirst { it.name.asString() == targetName }
        if (index >= 0) {
            return type.arguments.getOrNull(index)?.type?.resolve()
        }

        return declaration.superTypes
            .map { it.resolve() }
            .firstNotNullOfOrNull { findGenericArgument(it, targetName) }
    }

    internal fun rowMapperBasedResultSetMapper(
        resolver: Resolver,
        resultSetMapper: ClassName,
        rowMapper: ClassName,
        factoryMethod: String,
        resultType: KSType,
        rowType: KSType
    ): () -> ExtensionResult {
        fun mapperType(mapper: ClassName, type: KSType) = resolver.getClassDeclarationByName(mapper.canonicalName)!!
            .asType(listOf(resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(type), Variance.INVARIANT)))

        val functionDecl = resolver.getFunctionDeclarationsByName(resultSetMapper.canonicalName + "." + factoryMethod).first()
        val functionType = functionDecl.parametrized(mapperType(resultSetMapper, resultType), listOf(mapperType(rowMapper, rowType)))
        return {
            ExtensionResult.fromExecutable(functionDecl, functionType)
        }
    }

    fun hasDefaultConstructor(type: KSType): Boolean {
        val typeDeclaration = type.declaration as KSClassDeclaration
        val primaryConstructor = typeDeclaration.primaryConstructor
        return !typeDeclaration.isOpen() && primaryConstructor != null && primaryConstructor.parameters.isEmpty()
    }

    fun parameterMapperName(method: KSFunctionDeclaration, parameter: KSValueParameter, vararg names: String): String {
        val sb = StringBuilder("_" + method.simpleName.asString() + "_" + parameter.name!!.asString())
        for (name in names) {
            sb.append("_").append(name)
        }
        return sb.append("_parameterMapper").toString()
    }

    fun KSFunctionDeclaration.resultMapperName() = "_${this.simpleName.asString()}_resultMapper"


    fun KSFunctionDeclaration.queryMethodBuilder(resolver: Resolver): FunSpec.Builder {
        return overridingKeepAop(resolver);
    }
}


// todo tags
data class Mapper(val mapperType: KSType?, val tag: String?, val fieldTypeName: TypeName, val fieldName: String, val wrapper: ((CodeBlock) -> CodeBlock)?) {
    constructor(typeName: TypeName, name: String) : this(null, null, typeName, name, null)
    constructor(mapping: MappingData, typeName: TypeName, name: String) : this(mapping.mapper, mapping.tag, typeName, name, null)
    constructor(mapping: MappingData, typeName: TypeName, name: String, wrapper: ((CodeBlock) -> CodeBlock)?) : this(mapping.mapper, mapping.tag, typeName, name, wrapper)
}


