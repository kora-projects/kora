package io.koraframework.json.ksp.extension

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Variance
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.json.ksp.JsonTypes
import io.koraframework.json.ksp.isNativePackage
import io.koraframework.kora.app.ksp.extension.ExtensionResult
import io.koraframework.kora.app.ksp.extension.KoraExtension
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow

class JsonKoraExtension() : KoraExtension {
    override fun getDependencyGenerator(resolver: Resolver, type: KSType, tag: String?): (() -> ExtensionResult)? {
        if (tag != null) {
            return null
        }
        val tn = type.toTypeName()
        if (tn !is ParameterizedTypeName) {
            return null
        }
        if (tn.rawType == JsonTypes.jsonWriter) {
            val possibleJsonClass = type.arguments[0].type!!.resolve()
            if (tn.typeArguments.first().isNullable) {
                return nullableDelegate(resolver, type, "gen, o", "delegate.write(gen, o)")
            }
            val possibleJsonClassDeclaration = possibleJsonClass.declaration
            if (possibleJsonClassDeclaration !is KSClassDeclaration) {
                return null
            }
            if (possibleJsonClassDeclaration.isAnnotationPresent(JsonTypes.json) || possibleJsonClassDeclaration.isAnnotationPresent(JsonTypes.jsonWriterAnnotation)) {
                return generatedByProcessor(resolver, possibleJsonClassDeclaration, "JsonWriter")
            }
            return null
        }
        if (tn.rawType == JsonTypes.jsonReader) {
            val possibleJsonClass = type.arguments[0].type!!.resolve()
            if (possibleJsonClass.declaration.isNativePackage()) {
                return null
            }
            if (tn.typeArguments.first().isNullable) {
                return nullableDelegate(resolver, type, "parser", "delegate.read(parser)")
            }
            val possibleJsonClassDeclaration = possibleJsonClass.declaration
            if (possibleJsonClassDeclaration !is KSClassDeclaration) {
                return null
            }
            if (possibleJsonClassDeclaration.isAnnotationPresent(JsonTypes.json)
                || possibleJsonClassDeclaration.isAnnotationPresent(JsonTypes.jsonReaderAnnotation)
                || possibleJsonClassDeclaration.primaryConstructor?.isAnnotationPresent(JsonTypes.jsonReaderAnnotation) == true
            ) {
                return generatedByProcessor(resolver, possibleJsonClassDeclaration, "JsonReader")
            }
            return null
        }
        return null
    }

    private fun nullableDelegate(
        resolver: Resolver,
        type: KSType,
        lambdaParameters: String,
        delegateCall: String
    ): () -> ExtensionResult {
        val valueType = type.arguments[0].type!!.resolve()
        val mapperTypeName = type.toTypeName() as ParameterizedTypeName
        val mapperDeclaration = type.declaration as KSClassDeclaration
        val delegateType = mapperDeclaration.asType(
            listOf(
                resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(valueType.makeNotNullable()), Variance.INVARIANT)
            )
        )
        return {
            ExtensionResult.CodeBlockResult(
                type.declaration,
                { args ->
                    CodeBlock.builder()
                        .add("\n")
                        .addStatement("val delegate = %L", args)
                        .controlFlow("%T<%T> { $lambdaParameters ->", mapperTypeName.rawType, mapperTypeName.typeArguments.first()) {
                            addStatement(delegateCall)
                        }
                        .build()
                },
                type,
                null,
                listOf(delegateType),
                listOf(null)
            )
        }
    }
}
