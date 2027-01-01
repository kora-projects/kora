package io.koraframework.json.ksp.reader

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isPublic
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.json.ksp.JsonTypes
import io.koraframework.json.ksp.findAnnotatedFunction
import io.koraframework.json.ksp.jsonReaderName
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.internalIfNeeded
import io.koraframework.ksp.common.KspCommonUtils.isNullableThroughAliases
import io.koraframework.ksp.common.KspCommonUtils.toTypeName
import io.koraframework.ksp.common.exception.ProcessingErrorException

/**
 * Generates a delegating [io.koraframework.json.common.JsonReader] for a non-enum type that declares a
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

        val readFun = FunSpec.builder("read")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("parser", JsonTypes.jsonParser)
            .returns(typeName.copy(nullable = true))
            .apply {
                if (factory.valueNullable) {
                    addStatement("return %T.%N(valueReader.read(parser))", className, factory.methodName)
                } else {
                    addStatement("val value = valueReader.read(parser) ?: return null")
                    addStatement("return %T.%N(value)", className, factory.methodName)
                }
            }
            .build()

        return TypeSpec.classBuilder(declaration.jsonReaderName())
            .generated(DelegatingJsonReaderGenerator::class)
            .internalIfNeeded(declaration)
            .addSuperinterface(JsonTypes.jsonReader.parameterizedBy(typeName))
            .primaryConstructor(
                FunSpec.constructorBuilder()
                    .addParameter("valueReader", valueReaderType)
                    .build()
            )
            .addProperty(
                PropertySpec.builder("valueReader", valueReaderType, KModifier.PRIVATE)
                    .initializer("valueReader")
                    .build()
            )
            .addFunction(readFun)
            .addOriginatingKSFile(declaration)
            .build()
    }

    fun detectReaderFactory(declaration: KSClassDeclaration): ReaderFactory? {
        val (factory, isStatic) = declaration.findAnnotatedFunction(JsonTypes.jsonReaderAnnotation, "@JsonReader factory methods") ?: return null
        if (!isStatic) {
            throw ProcessingErrorException(
                "@JsonReader factory method must be static (declared in the companion object)",
                factory
            )
        }
        if (!factory.isPublic()) {
            throw ProcessingErrorException("@JsonReader factory method must be public", factory)
        }
        if (factory.parameters.size != 1) {
            throw ProcessingErrorException(
                "@JsonReader factory method must have exactly one parameter, got ${factory.parameters.size}",
                factory
            )
        }
        val returnDeclaration = factory.returnType?.resolve()?.declaration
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
        val valueType = factory.parameters[0].type.toTypeName()
        val valueNullable = factory.parameters[0].type.resolve().isNullableThroughAliases()
        return ReaderFactory(factory.simpleName.asString(), valueType, valueNullable)
    }
}
