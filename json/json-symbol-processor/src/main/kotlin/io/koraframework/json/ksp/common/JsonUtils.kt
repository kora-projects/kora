package io.koraframework.json.ksp.common

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.isConstructor
import com.google.devtools.ksp.isPublic
import com.google.devtools.ksp.symbol.*
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.KspCommonUtils.toTypeName
import io.koraframework.ksp.common.exception.ProcessingErrorException
import io.koraframework.ksp.common.generatedClassName
import io.koraframework.ksp.common.isJavaRecord
import java.util.*

fun isSealed(classDeclaration: KSClassDeclaration): Boolean {
    return classDeclaration.modifiers.contains(Modifier.SEALED)
}

fun jsonClassPackage(classDeclaration: KSClassDeclaration): String {
    return classDeclaration.packageName.asString()
}

fun KSClassDeclaration.jsonReaderName() = this.generatedClassName("JsonReader")
fun KSClassDeclaration.jsonWriterName() = this.generatedClassName("JsonWriter")

private val RESTRICTED_PACKAGES = listOf("java.", "javax.", "sun.", "com.sun.", "jdk.", "kotlin.")

fun KSDeclaration.isNativePackage(): Boolean {
    val packageOf = this.packageName.asString()
    return RESTRICTED_PACKAGES.stream().anyMatch { s -> packageOf.startsWith(s) }
}

fun KSValueParameter.findJsonField(): KSAnnotation? {
    val parameterAnnotation = findJsonField(this)
    if (parameterAnnotation != null) {
        return parameterAnnotation
    }
    val constructor = this.parent as KSFunctionDeclaration
    val jsonClass = constructor.parentDeclaration as KSClassDeclaration

    val primaryConstructorParameterAnnotation = jsonClass.primaryConstructor?.parameters?.find { it.name?.asString() == this.name?.asString() }?.let {
        findJsonField(it)
    }
    if (primaryConstructorParameterAnnotation != null) {
        return primaryConstructorParameterAnnotation
    }

    val fieldAnnotation = jsonClass.getAllProperties().find { it.simpleName.asString() == this.name?.asString() }?.let {
        findJsonField(it)
    }

    if (jsonClass.isJavaRecord()) {
        return jsonClass.getAllFunctions()
            .filter { it.simpleName.asString() == this.name?.asString() }
            .filter { it.parameters.isEmpty() }
            .filter { it.modifiers.contains(Modifier.PUBLIC) }
            .map { findJsonField(it) }
            .filterNotNull()
            .firstOrNull()
    }

    return fieldAnnotation
}

fun KSFunctionDeclaration.findJsonField(): KSAnnotation? {
    val functionAnnotation = findJsonField(this)
    if (functionAnnotation != null) {
        return functionAnnotation
    }
    val name = this.simpleName.asString()
    val jsonClass = this.parentDeclaration as KSClassDeclaration
    return jsonClass.getAllFunctions()
        .filter { it.isConstructor() }
        .flatMap { it.parameters }
        .filter { it.name?.asString() == name }
        .map { findJsonField(it) }
        .filterNotNull()
        .firstOrNull()
}

fun KSPropertyDeclaration.findJsonField(): KSAnnotation? {
    val fieldAnnotation = findJsonField(this)
    if (fieldAnnotation != null) {
        return fieldAnnotation
    }
    val jsonClass = when (this.parentDeclaration) {
        is KSFunctionDeclaration -> this.parentDeclaration?.parentDeclaration as KSClassDeclaration
        is KSClassDeclaration -> this.parentDeclaration as KSClassDeclaration
        else -> throw IllegalStateException("Kora internal error: unknown parent type for JSON property ${this.parentDeclaration?.qualifiedName?.asString()}: ${this.javaClass}")
    }

    val primaryConstructorParameterAnnotation = jsonClass.primaryConstructor?.parameters?.find { it.name?.asString() == this.simpleName.asString() }?.let {
        findJsonField(it)
    }
    if (primaryConstructorParameterAnnotation != null) {
        return primaryConstructorParameterAnnotation
    }
    return null
}

fun findJsonField(param: KSAnnotated): KSAnnotation? {
    return param.findAnnotation(JsonTypes.jsonFieldAnnotation)
}


fun KSClassDeclaration.discriminatorField(): String? {
    return discriminator()?.field
}

fun KSClassDeclaration.discriminator(): Discriminator? {
    if (this.packageName.asString() == "kotlin") {
        return null
    }
    if (this.modifiers.contains(Modifier.SEALED)) {
        val annotation = this.findAnnotation(JsonTypes.jsonDiscriminatorField)
        if (annotation != null) {
            return Discriminator(
                annotation.findValue<String>("value")!!,
                annotation.findValue<String>("defaultValue")
            )
        }
    }
    for (type in this.superTypes) {
        val supertype = type.resolve().declaration as KSClassDeclaration
        val discriminator = supertype.discriminator()
        if (discriminator != null) {
            return discriminator
        }
    }
    return null
}

data class Discriminator(val field: String, val defaultValue: String?)

fun KSClassDeclaration.discriminatorValues(): List<String> {
    val values = findAnnotation(JsonTypes.jsonDiscriminatorValue)
        ?.findValue<List<String>>("value")
        ?: return listOf(this.simpleName.asString())
    if (values.isEmpty()) {
        throw ProcessingErrorException(
            """
            Json discriminator value can't be empty:
              ${this.qualifiedName?.asString()}

            Problem:
              @JsonDiscriminatorValue declares an empty value array.

            Hint:
              A sealed JSON subtype must have at least one discriminator value so incoming JSON can be matched to that subtype.

            Fix:
              Add at least one discriminator value, or remove @JsonDiscriminatorValue to use the subtype simple name by default.
            """.trimIndent(),
            this
        )
    }
    return values
}


fun detectSealedHierarchyTypeVariables(jsonClassDeclaration: KSClassDeclaration, subclasses: List<KSClassDeclaration>): IdentityHashMap<KSTypeParameter, TypeName> {
    val subclassesSupertypes = subclasses.map { it.getAllSuperTypes().filter { it.declaration == jsonClassDeclaration }.first() }
    val map = IdentityHashMap<KSTypeParameter, TypeName>()
    val jsonClassTypeName = jsonClassDeclaration.toTypeName()

    for ((index, ksTypeParameter) in jsonClassDeclaration.typeParameters.withIndex()) {
        var typeName = (jsonClassTypeName as ParameterizedTypeName).typeArguments[index]
        val subtypeArgs = ArrayList<KSTypeParameter>()
        val rootTypeBounds = ksTypeParameter.bounds.map { it.toTypeName() }.toSet()
        for ((subclassIndex, subclass) in subclasses.withIndex()) {
            val supertype = subclassesSupertypes[subclassIndex]
            val supertypeArgument = supertype.arguments[index].type!!.resolve()
            val argDeclaration = supertypeArgument.declaration
            if (argDeclaration.qualifiedName?.asString() == "kotlin.Nothing") {
                continue
            }
            if (argDeclaration !is KSTypeParameter) {
                typeName = STAR
                continue
            }
            val subtypeArgument = subclass.typeParameters.filter { it.name == argDeclaration.name }.firstOrNull()
            if (subtypeArgument == null) {
                typeName = STAR
                continue
            }
            if (typeName != STAR) {
                subtypeArgs.add(subtypeArgument)
                val subtypeBounds = subtypeArgument.bounds.map { it.toTypeName() }.toSet()
                if (subtypeBounds != rootTypeBounds) {
                    typeName = STAR
                }
            }
        }
        subtypeArgs.forEach { map[it] = typeName }
    }
    return map
}

internal fun KSClassDeclaration.requireConcreteClass(mapperKind: String, noMapperReason: String, abstractProblem: String) {
    if (this.classKind != ClassKind.CLASS) {
        throw ProcessingErrorException(
            """
            Json$mapperKind can't be generated for type:
              ${this.qualifiedName!!.asString()}

            Problem:
              @Json$mapperKind can be generated only for concrete classes and data classes.

            Hint:
              Interfaces, annotations, enums, primitives, and arrays $noMapperReason

            Fix:
              Move @Json$mapperKind/@Json to a concrete class or data class, or provide a custom Json$mapperKind<${this.qualifiedName!!.asString()}> component.
            """.trimIndent(),
            this
        )
    }
    if (this.modifiers.contains(Modifier.ABSTRACT)) {
        throw ProcessingErrorException(
            """
            Json$mapperKind can't be generated for abstract type:
              ${this.qualifiedName!!.asString()}

            Problem:
              $abstractProblem

            Hint:
              Kora can generate ${mapperKind.lowercase()}s for concrete classes and data classes. Polymorphic sealed hierarchies must use the supported sealed JSON configuration.

            Fix:
              Make the type concrete, use a supported sealed hierarchy, or provide a custom Json$mapperKind<${this.qualifiedName!!.asString()}> component.
            """.trimIndent(),
            this
        )
    }
}

internal fun KSType.isJsonNullable() = declaration.let { it is KSClassDeclaration && it.toClassName() == JsonTypes.jsonNullable }

internal data class AnnotatedFunction(val function: KSFunctionDeclaration, val isStatic: Boolean)

internal fun KSClassDeclaration.findAnnotatedFunction(annotation: ClassName, functionKind: String): AnnotatedFunction? {
    val companion = this.declarations
        .filterIsInstance<KSClassDeclaration>()
        .firstOrNull { it.isCompanionObject }
    val companionFunctions = companion?.getAllFunctions().orEmpty().map { AnnotatedFunction(it, true) }
    val bodyFunctions = this.getAllFunctions().filter { !it.isConstructor() }.map { AnnotatedFunction(it, false) }
    val functions = (companionFunctions + bodyFunctions)
        .filter { it.function.isAnnotationPresent(annotation) }
        .toList()
    if (functions.size > 1) {
        throw ProcessingErrorException(
            "Type ${this.simpleName.asString()} has multiple $functionKind, only one is allowed",
            functions[1].function
        )
    }
    return functions.firstOrNull()
}

internal fun TypeSpec.Builder.addSubtypeDelegates(
    subtypes: List<KSClassDeclaration>,
    typeArgMap: IdentityHashMap<KSTypeParameter, TypeName>,
    delegateType: ClassName,
    fieldName: (KSClassDeclaration) -> String
) {
    val constructor = FunSpec.constructorBuilder()
    for (subtype in subtypes) {
        val name = fieldName(subtype)
        val type = delegateType.parameterizedBy(subtype.toTypeName(subtype.typeParameters.map { typeArgMap[it] ?: STAR }))
        constructor.addParameter(name, type)
        constructor.addStatement("this.%L = %L", name, name)
        this.addProperty(name, type, KModifier.PRIVATE)
    }
    this.primaryConstructor(constructor.build())
}

internal data class EnumValue(val type: TypeName, val accessor: String)

internal fun KSClassDeclaration.detectEnumValue(): EnumValue {
    for (function in this.getAllFunctions()) {
        if (function.isPublic() && function.parameters.isEmpty() && function.isAnnotationPresent(JsonTypes.json)) {
            val typeName = function.returnType!!.toTypeName()
            return EnumValue(typeName, function.simpleName.asString())
        }
    }
    val typeName = String::class.asTypeName()
    return EnumValue(typeName, "toString")
}

internal fun jsonPathFunction(): FunSpec = FunSpec.builder("__jsonPath")
    .addModifiers(KModifier.PRIVATE)
    .addParameter("__parser", JsonTypes.jsonParser)
    .returns(String::class)
    .addStatement("val __p = __parser.streamReadContext().pathAsPointer().toString()")
    .addStatement("return if (__p.isEmpty()) %S else __p", "<root>")
    .build()
