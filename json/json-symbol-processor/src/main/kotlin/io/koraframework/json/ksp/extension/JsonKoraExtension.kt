package io.koraframework.json.ksp.extension

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Variance
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.MAP
import com.squareup.kotlinpoet.MUTABLE_LIST
import com.squareup.kotlinpoet.MUTABLE_MAP
import com.squareup.kotlinpoet.MUTABLE_SET
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.SET
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.json.ksp.JsonTypes
import io.koraframework.json.ksp.isNativePackage
import io.koraframework.kora.app.ksp.extension.ExtensionResult
import io.koraframework.kora.app.ksp.extension.KoraExtension
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.getClassDeclarationByName

class JsonKoraExtension() : KoraExtension {
    private val readOnlyCollections = mapOf(
        MUTABLE_LIST.canonicalName to LIST,
        MUTABLE_SET.canonicalName to SET,
        MUTABLE_MAP.canonicalName to MAP
    )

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
            val delegateClass = if (tn.typeArguments.first().isNullable) {
                possibleJsonClass.makeNotNullable()
            } else {
                possibleJsonClass.toReadOnlyCollection(resolver)
            }
            if (delegateClass != null) {
                return delegating(resolver, type, delegateClass, "gen, o", CodeBlock.of("delegate.write(gen, o)"))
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
            if (tn.typeArguments.first().isNullable) {
                return delegating(resolver, type, possibleJsonClass.makeNotNullable(), "parser", CodeBlock.of("delegate.read(parser)"))
            }
            val readOnlyClass = possibleJsonClass.toReadOnlyCollection(resolver)
            if (readOnlyClass != null) {
                val toMutable = MemberName("kotlin.collections", "to" + possibleJsonClass.declaration.simpleName.asString(), isExtension = true)
                return delegating(resolver, type, readOnlyClass, "parser", CodeBlock.of("delegate.read(parser)?.%M()", toMutable))
            }
            if (possibleJsonClass.declaration.isNativePackage()) {
                return null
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

    private fun KSType.toReadOnlyCollection(resolver: Resolver): KSType? {
        val readOnlyName = readOnlyCollections[this.declaration.qualifiedName?.asString()] ?: return null
        val readOnlyClass = resolver.getClassDeclarationByName(readOnlyName)!!.asType(this.arguments)
        return readOnlyClass.takeUnless { this.isAssignableFrom(it) }
    }

    private fun KSType.hasTypeParameter(): Boolean {
        return this.declaration is KSTypeParameter || this.arguments.any { it.type?.resolve()?.hasTypeParameter() == true }
    }

    private fun delegating(resolver: Resolver, type: KSType, delegateClass: KSType, lambdaParameters: String, call: CodeBlock): (() -> ExtensionResult)? {
        if (type.hasTypeParameter()) {
            return null
        }
        val declaration = type.declaration as KSClassDeclaration
        fun typeFor(argument: KSType) = declaration.asType(
            listOf(resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(argument), Variance.INVARIANT))
        )
        return {
            val componentType = typeFor(type.arguments[0].type!!.resolve())
            ExtensionResult.CodeBlockResult(
                declaration,
                { args ->
                    CodeBlock.builder()
                        .add("\n")
                        .addStatement("val delegate = %L", args)
                        .controlFlow("%T { $lambdaParameters ->", componentType.toTypeName()) {
                            addStatement("%L", call)
                        }
                        .build()
                },
                componentType,
                null,
                listOf(typeFor(delegateClass)),
                listOf(null)
            )
        }
    }
}
