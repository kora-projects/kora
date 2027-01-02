package io.koraframework.json.ksp.writer

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeParameterResolver
import com.squareup.kotlinpoet.ksp.toTypeVariableName
import io.koraframework.json.ksp.JsonTypes
import io.koraframework.json.ksp.detectSealedHierarchyTypeVariables
import io.koraframework.json.ksp.jsonWriterName
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.collectFinalSealedSubtypes
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.internalIfNeeded
import io.koraframework.ksp.common.KspCommonUtils.isEffectivelyInternal
import io.koraframework.ksp.common.KspCommonUtils.toTypeName
import java.util.*
import kotlin.text.get

class SealedInterfaceWriterGenerator(private val resolver: Resolver) {

    fun generateSealedWriter(jsonClassDeclaration: KSClassDeclaration): TypeSpec {
        val typeParameterResolver = jsonClassDeclaration.typeParameters.toTypeParameterResolver()
        val subclasses = jsonClassDeclaration.collectFinalSealedSubtypes().toList()
        val typeArgMap = detectSealedHierarchyTypeVariables(resolver, jsonClassDeclaration, subclasses)
        val typeName = jsonClassDeclaration.toTypeName()
        val writerInterface = JsonTypes.jsonWriter.parameterizedBy(typeName)
        val typeBuilder = TypeSpec.classBuilder(jsonClassDeclaration.jsonWriterName())
            .generated(JsonWriterGenerator::class)
            .internalIfNeeded(jsonClassDeclaration)
            .addSuperinterface(writerInterface)
            .addOriginatingKSFile(jsonClassDeclaration)

        jsonClassDeclaration.typeParameters.forEach {
            val typeVariableName = it.toTypeVariableName(typeParameterResolver)
            typeBuilder.addTypeVariable(TypeVariableName.invoke(typeVariableName.name, typeVariableName.bounds, null))
        }

        addWriters(typeBuilder, subclasses, typeArgMap)

        val function = FunSpec.builder("write")
            .addModifiers(KModifier.PUBLIC, KModifier.OVERRIDE)
            .addParameter("_gen", JsonTypes.jsonGenerator)
            .addParameter("_object", typeName.copy(nullable = true))
        function.controlFlow("when (_object)") {
            addCode("null -> _gen.writeNull()\n")
            subclasses.forEach { sealedSub ->
                val writerName = getWriterFieldName(sealedSub)
                val subtypeTypeName = sealedSub.toTypeName(sealedSub.typeParameters.map { typeArgMap[it] ?: STAR })
                addCode("is %T -> %L.write(_gen, _object)\n", subtypeTypeName, writerName)
            }
        }
        typeBuilder.addFunction(function.build())
        return typeBuilder.build()
    }

    private fun addWriters(typeBuilder: TypeSpec.Builder, jsonElements: List<KSClassDeclaration>, typeArgMap: IdentityHashMap<KSTypeParameter, TypeName>) {
        val constructor = FunSpec.constructorBuilder()
        if (jsonElements.any { it.isEffectivelyInternal() }) constructor.addModifiers(KModifier.INTERNAL)
        jsonElements.forEach { sealedSub ->
            val fieldName = getWriterFieldName(sealedSub)
            val subtypeTypeName = sealedSub.toTypeName(sealedSub.typeParameters.map { typeArgMap[it] ?: STAR })
            val fieldType = JsonTypes.jsonWriter.parameterizedBy(subtypeTypeName)
            val readerField = PropertySpec.builder(fieldName, fieldType, KModifier.PRIVATE)
            constructor.addParameter(fieldName, fieldType)
            constructor.addStatement("this.%L = %L", fieldName, fieldName)
            typeBuilder.addProperty(readerField.build())
        }
        typeBuilder.primaryConstructor(constructor.build())
    }

    private fun getWriterFieldName(elem: KSClassDeclaration): String {
        return elem.simpleName.asString().replaceFirstChar { it.lowercaseChar() } + "Writer"
    }
}
