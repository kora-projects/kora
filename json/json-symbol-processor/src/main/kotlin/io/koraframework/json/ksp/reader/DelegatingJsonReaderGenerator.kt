package io.koraframework.json.ksp.reader

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isConstructor
import com.google.devtools.ksp.isPrivate
import com.google.devtools.ksp.isPublic
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.json.ksp.JsonTypes
import io.koraframework.json.ksp.jsonReaderName
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.resolveToUnderlying
import io.koraframework.ksp.common.KspCommonUtils.toTypeName
import io.koraframework.ksp.common.exception.ProcessingErrorException

/**
 * Generates a delegating [io.koraframework.json.common.JsonReader] for a type, including an enum, that declares a
 * `@JsonReader`-annotated static factory method `(V) -> T` (Kotlin: in the companion object). The JSON
 * value is read as `V` and passed to the factory (Jackson `@JsonCreator(mode = DELEGATING)` semantics).
 */
class DelegatingJsonReaderGenerator {
    data class ReaderFactory(val methodName: String, val valueType: TypeName, val valueNullable: Boolean)

    fun generate(declaration: KSClassDeclaration): TypeSpec {
        val className = declaration.toClassName()
        val typeName = declaration.toTypeName()
        val factory = detectReaderFactory(declaration)
            ?: throw ProcessingErrorException("No @JsonReader factory method found on ${declaration.simpleName.asString()}", declaration)
        val valueReaderType = JsonTypes.jsonReader.parameterizedBy(factory.valueType)

        val value = if (factory.valueNullable) {
            CodeBlock.of("%T.%N(valueReader.read(parser))", className, factory.methodName)
        } else {
            CodeBlock.of("valueReader.read(parser)?.let { %T.%N(it) }", className, factory.methodName)
        }

        val typeBuilder = TypeSpec.classBuilder(declaration.jsonReaderName())
            .generated(DelegatingJsonReaderGenerator::class)
            .addAnnotation(AnnotationSpec.builder(Suppress::class).addMember("%S", "DEPRECATION").build())
            .primaryConstructor(
                FunSpec.constructorBuilder()
                    .addParameter("valueReader", valueReaderType)
                    .build()
            )
            .addOriginatingKSFile(declaration)
        val readerType = JsonTypes.jsonReader.parameterizedBy(typeName)
        if (!isAccessibleFromPublicApi(declaration)) {
            return typeBuilder
                .addSuperinterface(readerType, CodeBlock.of("%T({ parser -> %L })", JsonTypes.jsonReader, value))
                .build()
        }
        return typeBuilder
            .addSuperinterface(readerType)
            .addProperty(
                PropertySpec.builder("valueReader", valueReaderType, KModifier.PRIVATE)
                    .initializer("valueReader")
                    .build()
            )
            .addFunction(
                FunSpec.builder("read")
                    .addModifiers(KModifier.OVERRIDE)
                    .addParameter("parser", JsonTypes.jsonParser)
                    .returns(typeName.copy(nullable = true))
                    .addStatement("return %L", value)
                    .build()
            )
            .build()
    }

    /**
     * A public `read` can't return a type that is not public, so the reader of such a type implements the interface by delegation.
     */
    private fun isAccessibleFromPublicApi(declaration: KSClassDeclaration): Boolean {
        return generateSequence<KSDeclaration>(declaration) { it.parentDeclaration }.all { it.isPublic() }
    }

    fun detectReaderFactory(declaration: KSClassDeclaration): ReaderFactory? {
        val companion = declaration.declarations
            .filterIsInstance<KSClassDeclaration>()
            .firstOrNull { it.isCompanionObject }
        val companionFactories = companion
            ?.getAllFunctions()
            ?.filter { it.isAnnotationPresent(JsonTypes.jsonReaderAnnotation) }
            ?.toList()
            .orEmpty()
        val bodyFactories = declaration.getAllFunctions()
            .filter { !it.isConstructor() }
            .filter { it.isAnnotationPresent(JsonTypes.jsonReaderAnnotation) }
            .toList()
        val factories = companionFactories + bodyFactories
        if (factories.isEmpty()) {
            return null
        }
        if (factories.size > 1) {
            throw ProcessingErrorException(
                "Type ${declaration.simpleName.asString()} has multiple @JsonReader factory methods, only one is allowed",
                factories[1]
            )
        }
        val factory = factories[0]
        if (factory !in companionFactories) {
            throw ProcessingErrorException(
                "@JsonReader factory method must be static (declared in the companion object)",
                factory
            )
        }
        if (!factory.isPublic()) {
            throw ProcessingErrorException("@JsonReader factory method must be public", factory)
        }
        if (companion?.isPrivate() == true) {
            throw ProcessingErrorException("@JsonReader factory method must be declared in a companion object that is not private", factory)
        }
        if (factory.parameters.size != 1) {
            throw ProcessingErrorException(
                "@JsonReader factory method must have exactly one parameter, got ${factory.parameters.size}",
                factory
            )
        }
        val returnDeclaration = factory.returnType?.resolveToUnderlying()?.declaration
        if (returnDeclaration != declaration) {
            throw ProcessingErrorException(
                "@JsonReader factory method must return ${declaration.simpleName.asString()}",
                factory
            )
        }
        val hasReaderConstructor = declaration.getConstructors().any {
            it.isAnnotationPresent(JsonTypes.jsonReaderAnnotation) || it.isAnnotationPresent(JsonTypes.json)
        }
        if (hasReaderConstructor) {
            throw ProcessingErrorException(
                "Type ${declaration.simpleName.asString()} has both a @JsonReader factory method and a @JsonReader/@Json constructor — only one is allowed",
                factory
            )
        }
        val nullableType = factory.parameters[0].type.resolve().findNullable()
        val valueType = nullableType?.toTypeName() ?: factory.parameters[0].type.toTypeName()
        return ReaderFactory(factory.simpleName.asString(), valueType, nullableType != null)
    }

    /**
     * Returns the nullable type behind this type: itself for `X?`, `String?` for `X` with `typealias X = String?`, null when the type is not nullable.
     */
    private fun KSType.findNullable(): KSType? {
        if (this.isMarkedNullable) return this
        val alias = this.declaration as? KSTypeAlias ?: return null
        return if (alias.typeParameters.isEmpty()) alias.type.resolve().findNullable() else null
    }
}
