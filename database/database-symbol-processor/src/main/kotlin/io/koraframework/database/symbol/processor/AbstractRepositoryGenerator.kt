package io.koraframework.database.symbol.processor

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunction
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.*
import io.koraframework.database.symbol.processor.DbUtils.addMapper
import io.koraframework.database.symbol.processor.DbUtils.findQueryMethods
import io.koraframework.database.symbol.processor.DbUtils.parseExecutorTag
import io.koraframework.database.symbol.processor.model.QueryParameter
import io.koraframework.database.symbol.processor.model.QueryParameterParser
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.FieldFactory

abstract class AbstractRepositoryGenerator(
    protected val resolver: Resolver,
    private val repositoryClassName: ClassName,
    private val connection: ClassName,
    private val connectionFactory: ClassName,
    private val parameterColumnMapper: ClassName,
    private val executorFieldName: String,
    private val parameterMappersPrefix: String
) : RepositoryGenerator {
    private val repositoryInterface = resolver.getClassDeclarationByName(resolver.getKSNameFromString(repositoryClassName.canonicalName))?.asStarProjectedType()

    override fun repositoryInterface() = repositoryInterface

    protected abstract fun isNativeType(type: KSType): Boolean

    protected abstract fun parseResultMapper(method: KSFunctionDeclaration, parameters: List<QueryParameter>, methodType: KSFunction): Mapper?

    protected abstract fun generate(
        typeBuilder: TypeSpec.Builder,
        methodNumber: Int,
        method: KSFunctionDeclaration,
        methodType: KSFunction,
        query: QueryWithParameters,
        parameters: List<QueryParameter>,
        resultMapper: String?,
        parameterMappers: FieldFactory
    ): FunSpec

    override fun generate(repositoryType: KSClassDeclaration, typeBuilder: TypeSpec.Builder, constructorBuilder: FunSpec.Builder): TypeSpec {
        enrichWithExecutor(repositoryType, typeBuilder, constructorBuilder)
        val repositoryResolvedType = repositoryType.asStarProjectedType()
        val resultMappers = FieldFactory(typeBuilder, constructorBuilder, "_result_mapper_")
        val parameterMappers = FieldFactory(typeBuilder, constructorBuilder, parameterMappersPrefix)

        var methodCounter = 1
        for (method in repositoryType.findQueryMethods()) {
            val methodType = method.asMemberOf(repositoryResolvedType)
            val parameters = QueryParameterParser.parse(connection, parameterColumnMapper, method, methodType, repositoryResolvedType)
            val queryAnnotation = method.findAnnotation(DbUtils.queryAnnotation)!!
            val queryString = queryAnnotation.findValue<String>("value")!!
            val query = QueryWithParameters.parse(queryString, parameters, method, methodType, repositoryResolvedType)
            val resultMapper = parseResultMapper(method, parameters, methodType)?.let { resultMappers.addMapper(it) }
            DbUtils.parseParameterMappers(method, parameters, query, parameterColumnMapper) { isNativeType(it) }
                .forEach { parameterMappers.addMapper(it) }
            val methodSpec = generate(typeBuilder, methodCounter, method, methodType, query, parameters, resultMapper, parameterMappers)
            typeBuilder.addFunction(methodSpec)
            methodCounter++
        }

        return typeBuilder.primaryConstructor(constructorBuilder.build()).build()
    }

    private fun enrichWithExecutor(repositoryElement: KSClassDeclaration, builder: TypeSpec.Builder, constructorBuilder: FunSpec.Builder) {
        builder.addProperty(executorFieldName, connectionFactory, KModifier.PRIVATE)
        builder.addSuperinterface(repositoryClassName)
        builder.addFunction(
            FunSpec.builder("executor")
                .addModifiers(KModifier.OVERRIDE)
                .returns(connectionFactory)
                .addStatement("return this.$executorFieldName")
                .build()
        )
        val executorTag = repositoryElement.parseExecutorTag()
        if (executorTag != null) {
            constructorBuilder.addParameter(
                ParameterSpec.builder(executorFieldName, connectionFactory).addAnnotation(executorTag).build()
            )
        } else {
            constructorBuilder.addParameter(executorFieldName, connectionFactory)
        }
        constructorBuilder.addStatement("this.$executorFieldName = $executorFieldName")
    }
}
