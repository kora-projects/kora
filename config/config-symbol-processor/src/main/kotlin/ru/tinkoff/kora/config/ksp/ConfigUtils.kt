package ru.tinkoff.kora.config.ksp

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.*
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.ksp.toTypeName
import ru.tinkoff.kora.common.util.Either
import ru.tinkoff.kora.ksp.common.AnnotationUtils.isAnnotationPresent
import ru.tinkoff.kora.ksp.common.JavaUtils.isRecord
import ru.tinkoff.kora.ksp.common.JavaUtils.recordComponentParameter
import ru.tinkoff.kora.ksp.common.JavaUtils.recordComponents
import ru.tinkoff.kora.ksp.common.MappingData
import ru.tinkoff.kora.ksp.common.exception.ProcessingError
import ru.tinkoff.kora.ksp.common.parseMappingData

object ConfigUtils {
    private fun KSAnnotated.isNullableAnnotated() = this.isAnnotationPresent { it.simpleName == "Nullable" }

    fun parseFields(resolver: Resolver, element: KSClassDeclaration): Either<List<ConfigField>, List<ProcessingError>> {
        val errors = arrayListOf<ProcessingError>()
        val seen = hashSetOf<String>()
        val fields = arrayListOf<ConfigField>()

        fun parseRecordFields(type: KSType, typeDecl: KSClassDeclaration) {
            require(typeDecl.isRecord()) { "should be record" }
            for (recordComponent in typeDecl.recordComponents()) {
                val recordComponentType = recordComponent.asMemberOf(type).returnType!!
                val name = recordComponent.simpleName.asString()
                if (seen.add(name)) {
                    val parameter = typeDecl.recordComponentParameter(recordComponent)
                    val isNullable = recordComponentType.isMarkedNullable
                        || recordComponentType.nullability != Nullability.NOT_NULL && (recordComponent.isNullableAnnotated() || parameter?.isNullableAnnotated() == true)
                    val mapping = recordComponent.parseMappingData().getMapping(ConfigClassNames.configValueExtractor)
                        ?: parameter?.parseMappingData()?.getMapping(ConfigClassNames.configValueExtractor)
                    fields.add(
                        ConfigField(
                            name, recordComponentType.toTypeName().copy(isNullable), isNullable, false, false, mapping
                        )
                    )
                }
            }
        }

        fun parsePojoFields(type: KSType, typeDecl: KSClassDeclaration) {
            require(typeDecl.classKind == ClassKind.CLASS) { "Method expecting class" }
            if (typeDecl.modifiers.contains(Modifier.ABSTRACT)) {
                errors.add(ProcessingError("Config annotated class can't be abstract", typeDecl))
                return
            }
            var equals: KSFunctionDeclaration? = null
            var hashCode: KSFunctionDeclaration? = null

            class FieldAndAccessors(var property: KSPropertyDeclaration? = null, var getter: KSFunctionDeclaration? = null, var setter: KSFunctionDeclaration? = null)

            val propertyMap = hashMapOf<String, FieldAndAccessors>()
            for (function in typeDecl.getDeclaredFunctions()) {
                val name = function.simpleName.asString()
                if (function.modifiers.contains(Modifier.PRIVATE)) {
                    continue
                }
                if (name == "equals" && function.parameters.size == 1) {
                    equals = function
                } else if (name == "hashCode" && function.parameters.isEmpty()) {
                    hashCode = function
                } else {
                    if (name.startsWith("get")) {
                        val propertyName = name.substring(3).replaceFirstChar { it.lowercaseChar() }
                        propertyMap.computeIfAbsent(propertyName) { FieldAndAccessors() }.getter = function
                    } else if (name.startsWith("set")) {
                        val propertyName = name.substring(3).replaceFirstChar { it.lowercaseChar() }
                        propertyMap.computeIfAbsent(propertyName) { FieldAndAccessors() }.setter = function
                    } else {
                        propertyMap.computeIfAbsent(name) { FieldAndAccessors() }.getter = function
                    }
                }
            }
            for (property in typeDecl.getAllProperties()) {
                propertyMap.computeIfAbsent(property.simpleName.asString()) { FieldAndAccessors() }.property = property
            }
            val properties = propertyMap.values.asSequence().filter { it.setter != null && it.getter != null && it.property != null }.toList()
            if (equals == null || hashCode == null) {
                errors.add(ProcessingError("Config annotated class must override equals and hashCode methods", typeDecl))
                return
            }
            properties.forEach { accessors ->
                val property = accessors.property!!
                val fieldType = property.asMemberOf(type)
                if (seen.add(property.simpleName.asString())) {
                    val isNullable = fieldType.isMarkedNullable
                        || fieldType.nullability != Nullability.NOT_NULL && (property.isNullableAnnotated() || accessors.getter!!.isNullableAnnotated())
                    val mapping = property.parseMappingData().getMapping(ConfigClassNames.configValueExtractor)
                    fields.add(ConfigField(property.simpleName.asString(), fieldType.toTypeName().copy(isNullable), isNullable, true, false, mapping))
                }
            }
        }

        fun parseDataClassFields(typeDecl: KSClassDeclaration) {
            require(typeDecl.classKind == ClassKind.CLASS) { "Method expecting class" }
            require(typeDecl.modifiers.contains(Modifier.DATA))
            if (typeDecl.modifiers.contains(Modifier.ABSTRACT)) {
                errors.add(ProcessingError("Config annotated class can't be abstract", typeDecl))
                return
            }
            val primaryConstructor = typeDecl.primaryConstructor!!
            for (parameter in primaryConstructor.parameters) {
                val name = parameter.name!!.asString()
                val fieldType = parameter.type.resolve()
                val isNullable = fieldType.isMarkedNullable
                val mapping = parameter.parseMappingData().getMapping(ConfigClassNames.configValueExtractor)
                fields.add(ConfigField(name, fieldType.toTypeName(), isNullable, parameter.hasDefault, false, mapping))
            }
        }

        fun parseInterfaceFields(type: KSType, typeDecl: KSClassDeclaration) {
            require(typeDecl.classKind == ClassKind.INTERFACE) { "Method expecting interface" }
            for (property in typeDecl.getAllProperties()) {
                val name = property.simpleName.asString()
                val propertyType = property.type.resolve()
                val isNullable = propertyType.nullability == Nullability.NULLABLE
                val mapping = property.parseMappingData().getMapping(ConfigClassNames.configValueExtractor)
                fields.add(
                    ConfigField(
                        name, propertyType.toTypeName().copy(isNullable), isNullable, false, true, mapping
                    )
                )
            }
            for (function in typeDecl.getAllFunctions()) {
                when (function.simpleName.asString()) {
                    "equals" -> {
                        if (function.parameters.size == 1) {
                            continue
                        }
                    }

                    "hashCode" -> {
                        if (function.parameters.isEmpty()) {
                            continue
                        }
                    }

                    "toString" -> {
                        if (function.parameters.isEmpty()) {
                            continue
                        }
                    }

                }
                if (function.parameters.isNotEmpty()) {
                    if (!function.isAbstract) {
                        // todo are default java functions abstract?
                        continue
                    } else {
                        errors.add(ProcessingError("Config has non default method with arguments: ${function.simpleName.asString()}", function))
                        return
                    }
                }
                if (function.returnType == resolver.builtIns.unitType) {
                    if (!function.isAbstract) {
                        continue
                    }
                    errors.add(ProcessingError("Config has non default method returning void", function))
                    return
                }
                if (function.typeParameters.isNotEmpty()) {
                    errors.add(ProcessingError("Config has method with type parameters", function))
                    return
                }
                val functionType = function.asMemberOf(type)
                val name = function.simpleName.asString()
                if (seen.add(name)) {
                    val isNullable = functionType.returnType!!.nullability == Nullability.NULLABLE || function.isAnnotationPresent { it.simpleName == "Nullable" }
                    val mapping = function.parseMappingData().getMapping(ConfigClassNames.configValueExtractor)
                    fields.add(
                        ConfigField(
                            name, functionType.returnType!!.toTypeName().copy(isNullable), isNullable, !function.isAbstract, false, mapping
                        )
                    )
                }
            }
        }

        val type = element.asType(listOf())
        if (element.isRecord()) {
            parseRecordFields(type, element)
        } else if (element.classKind == ClassKind.INTERFACE) {
            parseInterfaceFields(type, element)
        } else if (element.classKind == ClassKind.CLASS && element.modifiers.contains(Modifier.DATA)) {
            parseDataClassFields(element)
        } else if (element.classKind == ClassKind.CLASS && element.getConstructors().any { it.modifiers.contains(Modifier.PUBLIC) && it.parameters.isEmpty() }) {
            parsePojoFields(type, element)
        } else {
            return Either.right(
                listOf(
                    ProcessingError(
                        "typeElement should be interface, data class or java record, got " + element.classKind,
                        element
                    )
                )
            )
        }
        return if (errors.isEmpty()) {
            Either.left(fields)
        } else {
            Either.right(errors)
        }
    }

    data class ConfigField(val name: String, val typeName: TypeName, val isNullable: Boolean, val hasDefault: Boolean, val isVal: Boolean, val mapping: MappingData?)
}
