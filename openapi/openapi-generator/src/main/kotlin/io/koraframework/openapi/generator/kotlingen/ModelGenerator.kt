package io.koraframework.openapi.generator.kotlingen

import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import io.koraframework.openapi.generator.common.Classes
import io.koraframework.openapi.generator.common.ModelHierarchy.AllowedValues
import io.koraframework.openapi.generator.common.ModelHierarchy.InlineEnum
import io.koraframework.openapi.generator.common.Unions
import io.koraframework.openapi.generator.common.Unions.JsonValueKind
import io.koraframework.openapi.generator.common.Unions.OneOfMember
import org.openapitools.codegen.CodegenModel
import org.openapitools.codegen.CodegenProperty
import org.openapitools.codegen.model.ModelsMap
import java.nio.file.Path


class ModelGenerator : AbstractKotlinGenerator<ModelsMap>() {
    override fun generate(ctx: ModelsMap): FileSpec {
        val model = ctx.models.single().model
        val type = when {
            model.isEnum -> buildEnum(ctx, model)
            model.discriminator != null -> buildSealed(ctx, model)
            Unions.isUnionWithoutDiscriminator(model) -> buildOneOfWithoutDiscriminator(model)
            else -> buildRecord(ctx, model)
        }
        writeEnumMapperModules(ctx)
        return FileSpec.get(modelPackage, type)
    }

    private fun buildRecord(ctx: ModelsMap, model: CodegenModel): TypeSpec {
        val b = TypeSpec.classBuilder(model.classname)
        if (model.allVars.isNullOrEmpty()) {
            return b.build()
        }
        b.addModifiers(KModifier.DATA)
        buildAdditionalModelTypeAnnotations().forEach { b.addAnnotation(it) }
        for (field in model.allVars) {
            b.addKdoc("@param %N %L, %L\n", field.name, field.description ?: field.baseName, if (field.example == null) "" else "(example: " + field.example + ")")
        }
        if (params.enableValidation) {
            b.addAnnotation(Classes.valid.asKt())
        }
        b.addAnnotation(Classes.json.asKt())
        val superinterfaces = mutableSetOf<ClassName>()
        val discriminatorFields = mutableSetOf<String>()
        val discriminatorValues = mutableSetOf<String>()
        val superInterfaceFields = mutableMapOf<String, CodegenProperty>()
        val superModelFields = mutableMapOf<String, CodegenProperty>()
        if (model.composedSchemas?.allOf != null) {
            for (codegenProperty in model.composedSchemas.allOf) {
                if (codegenProperty.isModel) {
                    for (variable in codegenProperty.vars) {
                        if (!variable.isAnyType) {
                            superModelFields[variable.name] = variable
                        }
                    }
                }
            }
        }
        for (entry in models.entries) {
            val m = entry.value.models.single().model
            Unions.unionMemberSchemas(m)?.let {
                var isSuper = false
                for (codegenProperty in it) {
                    if (codegenProperty.getDataType() != null && codegenProperty.getDataType() == model.getDataType() || unions.isOneOfMember(codegenProperty, model)) {
                        superinterfaces.add(asType(m).asKt() as ClassName)
                        isSuper = true
                        break
                    }
                }
                if (isSuper) {
                    for (prop in m.allVars) {
                        superInterfaceFields[prop.name] = prop
                    }
                }
            }
            if (m.discriminator != null) {
                var isSuper = false
                for (mappedModel in hierarchy.discriminatorMappedModels(m)) {
                    if (mappedModel.modelName == model.classname) {
                        superinterfaces.add(asType(m).asKt() as ClassName)
                        discriminatorFields.add(m.discriminator.propertyName)
                        discriminatorValues.add(mappedModel.mappingName)
                        isSuper = true
                        val parentDiscriminatorField = m.allVars.firstOrNull { p -> p.name.equals(m.discriminator.propertyName) }
                        if (parentDiscriminatorField != null) {
                            if (model.allVars.none { p -> p.name.equals(parentDiscriminatorField.name) }) {
                                val field = parentDiscriminatorField.clone()
                                field.isOverridden = true
                                model.allVars.add(field)
                                model.requiredVars.add(field)
                                superInterfaceFields[field.name] = field
                            }
                        }
                    }
                }
                if (isSuper) {
                    for (prop in m.allVars) {
                        superModelFields[prop.name] = prop
                        superInterfaceFields[prop.name] = prop
                    }
                }
            }
        }
        if (discriminatorFields.size > 1) {
            throw IllegalArgumentException(multipleDiscriminatorFieldsError(model, discriminatorFields))
        }
        if (!discriminatorFields.isEmpty()) {
            b.addAnnotation(
                AnnotationSpec.builder(Classes.jsonDiscriminatorValue.asKt())
                    .addMember("value = %L", discriminatorValues.map { d -> CodeBlock.of("%S", d) }.joinToCode(", ", "[", "]")).build()
            )
        }
        b.addSuperinterfaces(superinterfaces)
        val constructor = FunSpec.constructorBuilder()

        data class Field(val name: String, val jsonName: String, val type: TypeName, val required: Boolean, val nullable: Boolean)

        val fields = mutableListOf<Field>()
        val valueChecks = CodeBlock.builder()
        for (f in model.allVars) {
            var field = f
            superInterfaceFields[field.name]?.let {
                if (it.required) {
                    field.required = true
                }
            }
            checkSealedParentProperty(model, field)
            if (field.name in discriminatorFields) {
                hierarchy.requireDiscriminatorProperty(model, field)
            }
            if (field.isAnyType) {
                var parentFieldMaybe = superModelFields[field.name]
                if (parentFieldMaybe == null) {
                    parentFieldMaybe = superModelFields[field.name]
                }
                if (parentFieldMaybe != null) {
                    field = parentFieldMaybe
                }
            }
            var fieldType = fieldType(field)
            val inlineEnum = hierarchy.inlineEnum(model, field)
            val enumModel = inlineEnum?.let { enumModel(it) }
            if (inlineEnum != null && enumModel != null) {
                val enumClassName = ClassName(modelPackage, inlineEnum.owner.classname, enumModel.name)
                if (inlineEnum.owner == model) {
                    b.addType(buildEnum(ctx, enumModel))
                }
                fieldType = inlineEnumFieldType(field, enumClassName)
            }
            @Suppress("UNCHECKED_CAST")
            val anyOfTypes = field.vendorExtensions[Unions.ANY_OF_TYPES_EXTENSION] as List<CodegenProperty>?
            if (anyOfTypes != null) {
                // members of an anyOf declare the property with different types: its value is one of them
                val valueType = ClassName(modelPackage, model.classname, capitalize(field.name) + "Value")
                val members = anyOfTypes.map { OneOfMember(null, it) }
                b.addType(buildUnion(valueType, "anyOf", "Property `${field.baseName}` of OpenAPI schema `${model.name}`", field.description, members).build())
                fieldType = fieldType(field, valueType)
            }
            hierarchy.allowedValues(model, field)?.let { valueChecks.add(allowedValuesCheck(model, field, it)) }
            val validatedType = if (params.enableValidation) withItemsValidation(fieldType, field, "model `${model.name}`") else fieldType
            val p = ParameterSpec.builder(field.name, validatedType)
            if (field.name != field.baseName) {
                p.addAnnotation(AnnotationSpec.builder(Classes.jsonField.asKt()).useSiteTarget(AnnotationSpec.UseSiteTarget.PROPERTY).addMember("value = %S", field.baseName).build())
                p.addAnnotation(AnnotationSpec.builder(Classes.jsonField.asKt()).useSiteTarget(AnnotationSpec.UseSiteTarget.PARAM).addMember("value = %S", field.baseName).build())
            }
            if (params.enableValidation) {
                getValidation(field, "model `${model.name}`").forEach { p.addAnnotation(it.toBuilder().useSiteTarget(AnnotationSpec.UseSiteTarget.FIELD).build()) }
            }
            if (field.isNullable) {
                if (field.required) {
                    p.defaultValue("null")
                } else {
                    p.defaultValue("%T.undefined()", Classes.jsonNullable.asKt())
                }
            } else if (!field.required) {
                p.defaultValue("null")
            } else if (field.defaultValue != null) {
                when {
                    // the codegen gives an inline enum default as a value literal, the parameter needs the constant
                    enumModel != null -> if (!field.isContainer) {
                        enumConstantName(enumModel, field.defaultValue)?.let { p.defaultValue("%T.%N", fieldType, it) }
                    }
                    // the sealed parent declares the property as a plain value, so the inline enum of the subtype has no class and its default is that value
                    field.isInnerEnum -> if (!field.isContainer) {
                        p.defaultValue("%L", field.defaultValue)
                    }
                    // the codegen gives a map default as a Java `new HashMap<..>()` expression
                    field.isMap -> p.defaultValue("mapOf()")
                    // an object default has no Kotlin literal, Java ignores model defaults too
                    field.isModel || field.isFreeFormObject || field.isAnyType -> {}
                    else -> p.defaultValue("%L", field.defaultValue)
                }
            }
            if (field.required && field.isNullable) {
                p.addAnnotation(AnnotationSpec.builder(Classes.jsonInclude.asKt()).addMember("value = %T.ALWAYS", Classes.jsonInclude.nestedClass("IncludeType").asKt()).build())
            }
            fields.add(Field(field.name, field.baseName, fieldType, field.required, fieldType.isNullable))
            constructor.addParameter(p.build())
            val prop = PropertySpec.builder(field.name, validatedType).initializer(field.name)
            if (superInterfaceFields.contains(field.name)) {
                prop.addModifiers(KModifier.OVERRIDE)
            }
            b.addProperty(prop.build())
        }
        b.primaryConstructor(constructor.build())
        if (valueChecks.isNotEmpty()) {
            b.addInitializerBlock(valueChecks.build())
        }
        if (fields.any { it.required && it.nullable }) {
            val c = FunSpec.constructorBuilder()
                .addAnnotation(Classes.jsonReaderAnnotation.asKt())
            val args = mutableListOf<CodeBlock>()
            for (f in fields) {
                val jsonField = if (f.jsonName != f.name) AnnotationSpec.builder(Classes.jsonField.asKt()).addMember("value = %S", f.jsonName).build() else null
                if (f.required && f.nullable) {
                    c.addParameter(
                        ParameterSpec.builder(f.name, Classes.jsonNullable.asKt().parameterizedBy(f.type))
                            .addAnnotations(listOfNotNull(jsonField))
                            .build()
                    )
                    args.add(CodeBlock.of("\n  %N. let { if (it.isDefined) it.value() else throw IllegalArgumentException(%S) }", f.name, "Field '${f.name}' was not found in parsed json"))
                } else {
                    c.addParameter(ParameterSpec.builder(f.name, f.type).addAnnotations(listOfNotNull(jsonField)).build())
                    args.add(CodeBlock.of("\n  %N", f.name))
                }
            }
            c.callThisConstructor(args)
            b.addFunction(c.build())
        }
        return b.build()
    }

    private fun buildSealed(ctx: ModelsMap, model: CodegenModel): TypeSpec {
        hierarchy.discriminatorMappedModels(model)
        val b = TypeSpec.interfaceBuilder(model.classname)
            .addModifiers(KModifier.SEALED)
            .addAnnotation(generated())
            .addKdoc("%L", model.description ?: model.classname)
            .addAnnotation(Classes.json.asKt())
            .addAnnotation(
                AnnotationSpec.builder(Classes.jsonDiscriminatorField.asKt())
                    .addMember("value = %S", model.discriminator.propertyBaseName)
                    .build()
            )
        buildAdditionalModelTypeAnnotations().forEach { b.addAnnotation(it) }
        if (params.enableValidation) {
            b.addAnnotation(Classes.valid.asKt())
        }

        for (field in model.allVars) {
            if (field.name == model.discriminator.propertyName) {
                hierarchy.requireDiscriminatorProperty(model, field)
            }
            var type = fieldType(field)
            val inlineEnum = hierarchy.inlineEnum(model, field)
            if (inlineEnum != null) {
                // subtypes override this property, so they share the enum nested here instead of declaring one each
                val enumModel = enumModel(inlineEnum)
                if (inlineEnum.owner == model) {
                    b.addType(buildEnum(ctx, enumModel))
                }
                type = inlineEnumFieldType(field, ClassName(modelPackage, inlineEnum.owner.classname, enumModel.name))
            }
            val prop = PropertySpec.builder(field.name, type)
            field.description?.let {
                prop.addKdoc("%L", it)
            }
            b.addProperty(prop.build())
        }

        return b.build()
    }

    private fun buildEnum(ctx: ModelsMap, model: CodegenModel): TypeSpec {
        val contextModel = ctx.models.first().model
        val enumClassName = if (contextModel == model)
            ClassName(modelPackage, model.classname)
        else
            ClassName(modelPackage, contextModel.classname, model.name)
        val b = TypeSpec.enumBuilder(enumClassName)
            .addAnnotation(generated())
        buildAdditionalEnumTypeAnnotations().forEach { b.addAnnotation(it) }
        val enumVars = model.allowableValues["enumVars"] as List<Map<String, Any>>
        for (enumVar in enumVars) {
            val enumName = enumVar["name"].toString()
            b.addEnumConstant(
                enumName, TypeSpec.anonymousClassBuilder()
                    .addSuperclassConstructorParameter("Constants.%L", enumName)
                    .build()
            )
        }
        b.addProperty(PropertySpec.builder("value", enumValueType(model)).initializer("value").build())
        b.primaryConstructor(
            FunSpec.constructorBuilder()
                .addModifiers(KModifier.PRIVATE)
                .addParameter("value", enumValueType(model))
                .build()
        )
        b.addFunction(
            FunSpec.builder("toString")
                .addModifiers(KModifier.OVERRIDE)
                .returns(String::class)
                .addStatement(if (enumValueType(model) == STRING) "return value" else "return value.toString()")
                .build()
        )
        b.addType(
            TypeSpec.companionObjectBuilder()
                .addProperty(PropertySpec.builder("values", ARRAY.parameterizedBy(enumClassName), KModifier.PRIVATE).initializer("entries.toTypedArray()").build())
                .addFunction(
                    FunSpec.builder("fromValue")
                        .addAnnotation(JvmStatic::class)
                        .addParameter("value", enumValueType(model))
                        .returns(enumClassName)
                        .addStatement("return values.firstOrNull { it.value == value } ?: throw %T(%S + value + %S)", IllegalArgumentException::class, "Unexpected value '", "'")
                        .build()
                )
                .build()
        )
        val constants = TypeSpec.objectBuilder("Constants")
            .addAnnotation(generated())
        for (enumVar in enumVars) {
            val enumName = enumVar["name"].toString()
            constants.addProperty(enumConstant(enumName, enumValueType(model), enumVar["value"].toString()))
        }
        b.addType(constants.build())

        return b.build()
    }

    /**
     * Enum values come from [io.koraframework.openapi.generator.KoraCodegen.toEnumValue] as Java literals,
     * so they are rewritten as Kotlin ones here.
     */
    private fun enumConstant(name: String, type: TypeName, value: String): PropertySpec {
        if (type == java.math.BigDecimal::class.asClassName()) {
            // new BigDecimal("1.5") -> BigDecimal("1.5"), which is not a compile-time constant
            return PropertySpec.builder(name, type).initializer("%T(%L)", type, value.substringAfter('(').removeSuffix(")")).build()
        }
        val literal = when (type) {
            LONG -> value.removeSuffix("l") + "L"
            STRING -> value.replace("$", "\\$")
            else -> value
        }
        return PropertySpec.builder(name, type, KModifier.CONST).initializer("%L", literal).build()
    }

    private fun writeEnumMapperModules(ctx: ModelsMap) {
        val model = ctx.models.first().model
        if (model.isEnum) {
            val enumClassName = ClassName(modelPackage, model.classname)
            buildEnumMapperModuleFile(enumMapperModuleName(enumClassName), listOf(enumClassName to model)).writeTo(Path.of(outputFolder))
            return
        }
        // the enum a subtype shares with its sealed parent has its mappers in the module of the parent
        val nestedEnums = model.allVars.mapNotNull { hierarchy.inlineEnum(model, it) }.filter { it.owner == model }.map {
            val enumModel = enumModel(it)
            ClassName(modelPackage, model.classname, enumModel.name) to enumModel
        }
        if (nestedEnums.isEmpty()) {
            return
        }
        val moduleName = nestedEnumMapperModuleName(model.classname)
        buildEnumMapperModuleFile(moduleName, nestedEnums).writeTo(Path.of(outputFolder))
    }

    // the writer writes the field, not @JsonDiscriminatorValue, and an enum shared with the sealed parent has the values of every subtype
    private fun allowedValuesCheck(model: CodegenModel, field: CodegenProperty, allowed: AllowedValues): CodeBlock {
        val jsonNullable = field.isNullable && !field.required
        val value = if (jsonNullable) CodeBlock.of("%N.value()", field.name) else CodeBlock.of("%N", field.name)
        val enumType = allowed.enumType?.asKt()
        var condition = allowed.constants
            .map { if (enumType == null) CodeBlock.of("%L != %S", value, it) else CodeBlock.of("%L != %T.%N", value, enumType, it) }
            .joinToCode(" && ")
        if (jsonNullable) {
            condition = CodeBlock.of("%N.isDefined && %L != null && %L", field.name, value, condition)
        } else if (field.isNullable || !field.required) {
            condition = CodeBlock.of("%L != null && %L", value, condition)
        }
        val expected = allowed.values.joinToString(" or ") { "'$it'" }
        val message = "${if (allowed.discriminator) "Discriminator field" else "Field"} '${field.baseName}' of ${model.classname} must be $expected, but was '"
        return CodeBlock.builder()
            .beginControlFlow("if (%L)", condition)
            .addStatement("throw %T(%S + %L + %S)", IllegalArgumentException::class, message, value, "'")
            .endControlFlow()
            .build()
    }

    private fun inlineEnumFieldType(field: CodegenProperty, enumClassName: ClassName): TypeName {
        return fieldType(field, if (field.isContainer) withInnermostType(asType(field).asKt(), enumClassName) else enumClassName)
    }

    private fun enumModel(inlineEnum: InlineEnum): CodegenModel {
        val source = inlineEnum.source()
        return CodegenModel().also {
            it.name = source.enumName
            it.allowableValues = HashMap(source.allowableValues).also { values -> values["enumVars"] = hierarchy.inlineEnumVars(inlineEnum) }
            it.dataType = source.dataType
            it.description = source.description
            it.vendorExtensions = source.vendorExtensions
            it.isString = source.isString
            it.isLong = source.isLong
            it.isInteger = source.isInteger
            it.isBoolean = source.isBoolean
            it.isFloat = source.isFloat
            it.isDouble = source.isDouble
            it.isDecimal = source.isDecimal
            it.isNumber = source.isNumber
        }
    }

    private fun enumConstantName(enumModel: CodegenModel, value: String): String? {
        val enumVars = enumModel.allowableValues["enumVars"] as List<Map<String, Any>>
        return enumVars.firstOrNull { it["value"].toString() == value }?.get("name")?.toString()
    }

    private fun withInnermostType(type: TypeName, inner: TypeName): TypeName =
        if (type is ParameterizedTypeName) type.rawType.parameterizedBy(type.typeArguments.dropLast(1) + withInnermostType(type.typeArguments.last(), inner))
        else inner

    private fun enumMapperModuleName(enumClassName: ClassName): String = enumClassName.simpleNames.joinToString("") + "MapperModule"

    private fun nestedEnumMapperModuleName(ownerName: String): String {
        val baseName = ownerName + "__NestedEnumMapperModule"
        val allModels = models.values.flatMap { value -> value.models.map { it.model } }
        val reserved = buildSet {
            allModels.mapTo(this) { it.classname }
            allModels.filter { it.isEnum }.mapTo(this) { enumMapperModuleName(ClassName(modelPackage, it.classname)) }
        }
        var candidate = baseName
        var suffix = 2
        while (candidate in reserved) {
            candidate = baseName + suffix++
        }
        return candidate
    }

    private fun buildEnumMapperModuleFile(moduleName: String, enums: List<Pair<ClassName, CodegenModel>>): FileSpec {
        val module = TypeSpec.interfaceBuilder(moduleName)
            .addAnnotation(generated())
            .addAnnotation(Classes.module.asKt())
        for ((enumClassName, model) in enums) {
            addEnumMapperFactories(module, enumClassName, model)
        }
        return FileSpec.get(modelPackage, module.build())
    }

    private fun addEnumMapperFactories(module: TypeSpec.Builder, enumClassName: ClassName, model: CodegenModel) {
        val valueType = enumValueType(model)
        val valueAsString = if (valueType == STRING) "it.value" else "it.value.toString()"
        val methodPrefix = enumClassName.simpleName.replaceFirstChar { it.lowercase() }
        module.addFunction(
            FunSpec.builder(methodPrefix + "JsonWriter")
                .addAnnotation(Classes.defaultComponent.asKt())
                .addParameter("delegate", Classes.jsonWriter.asKt().parameterizedBy(valueType))
                .returns(Classes.jsonWriter.asKt().parameterizedBy(enumClassName))
                .addStatement("return %T(%T.entries.toTypedArray(), %T::value, delegate)", Classes.enumJsonWriter.asKt(), enumClassName, enumClassName)
                .build()
        )
        module.addFunction(
            FunSpec.builder(methodPrefix + "JsonReader")
                .addAnnotation(Classes.defaultComponent.asKt())
                .addParameter("delegate", Classes.jsonReader.asKt().parameterizedBy(valueType))
                .returns(Classes.jsonReader.asKt().parameterizedBy(enumClassName))
                .addStatement("return %T(%T.entries.toTypedArray(), %T::value, delegate)", Classes.enumJsonReader.asKt(), enumClassName, enumClassName)
                .build()
        )
        if (params.codegenMode.isClient) {
            module.addFunction(
                FunSpec.builder(methodPrefix + "StringParameterConverter")
                    .addAnnotation(Classes.defaultComponent.asKt())
                    .returns(Classes.stringParameterConverter.asKt().parameterizedBy(enumClassName))
                    .addStatement("return %T(%T.entries.toTypedArray()) { %L }", Classes.enumStringParameterConverter.asKt(), enumClassName, valueAsString)
                    .build()
            )
        } else {
            module.addFunction(
                FunSpec.builder(methodPrefix + "StringParameterReader")
                    .addAnnotation(Classes.defaultComponent.asKt())
                    .returns(Classes.stringParameterReader.asKt().parameterizedBy(enumClassName))
                    .addStatement("return %T(%T.entries.toTypedArray()) { %L }", Classes.enumStringParameterReader.asKt(), enumClassName, valueAsString)
                    .build()
            )
        }
    }

    private fun fieldType(field: CodegenProperty, type: TypeName = asType(field).asKt()): TypeName {
        return when {
            field.isNullable && !field.required -> Classes.jsonNullable.asKt().parameterizedBy(type)
            !field.required || field.isNullable -> type.copy(true)
            else -> type
        }
    }

    private fun enumValueType(model: CodegenModel): TypeName {
        if (model.isString) {
            return String::class.asClassName()
        }
        if (model.isLong || "Long" == model.dataType) {
            return LONG
        }
        if (model.isInteger || "Integer" == model.dataType) {
            return INT
        }
        if ("BigDecimal" == model.dataType) {
            return java.math.BigDecimal::class.asClassName()
        }
        if (model.isDouble || "Double" == model.dataType) {
            return DOUBLE
        }
        if (model.isFloat || "Float" == model.dataType) {
            return FLOAT
        }
        if (model.isBoolean || "Boolean" == model.dataType) {
            return BOOLEAN
        }
        if (model.dataType != null && model.dataType.isNotBlank()) {
            return ClassName.bestGuess(model.dataType)
        }
        return Any::class.asTypeName()
    }

    private fun buildOneOfWithoutDiscriminator(model: CodegenModel): TypeSpec {
        val b = buildUnion(ClassName(modelPackage, model.classname), Unions.unionKeyword(model), "OpenAPI schema `${model.name}`", model.description, unions.oneOfWithoutDiscriminatorMembers(model))
        buildAdditionalModelTypeAnnotations().forEach { b.addAnnotation(it) }
        return b.build()
    }

    /**
     * A sealed interface of a oneOf or an anyOf without a discriminator. JSON is written by the actual subtype.
     * JSON is read by the kind of the JSON value when every subtype is read from a kind of its own, otherwise
     * a reader has nothing to choose a subtype by and has to be provided by an application.
     */
    private fun buildUnion(selfType: ClassName, keyword: String, source: String, description: String?, members: List<OneOfMember>): TypeSpec.Builder {
        val name = selfType.simpleName
        val b = TypeSpec.interfaceBuilder(name)
            .addModifiers(KModifier.SEALED)
            .addAnnotation(generated())
            .addKdoc("%L\n\n", description ?: name)
        // subtype -> the type its JSON reader and writer are for: the subtype itself for an object schema, the wrapped value otherwise
        val subtypes = LinkedHashMap<ClassName, TypeName>()
        // subtype name -> the java type of its value, the kind of the JSON value it is read from is told by it
        val javaValueTypes = LinkedHashMap<String, com.palantir.javapoet.TypeName>()
        var hasValues = false
        for (member in members) {
            val memberModel = member.model()
            if (memberModel != null) {
                val subtype = asType(memberModel).asKt() as ClassName
                subtypes[subtype] = subtype
                javaValueTypes[subtype.simpleName] = asType(memberModel)
                continue
            }
            // a string, a number, an array, a map or an enum can't implement the interface, so it is wrapped
            val javaValueType = asType(member.property()).box().withoutAnnotations()
            val valueType = javaValueType.asKt().copy(nullable = false, annotations = emptyList())
            val subtype = selfType.nestedClass(Unions.oneOfValueName(javaValueType))
            if (subtypes.putIfAbsent(subtype, valueType) == null) {
                hasValues = true
                javaValueTypes[subtype.simpleName] = javaValueType
                b.addType(
                    TypeSpec.classBuilder(subtype.simpleName)
                        .addAnnotation(generated())
                        .addModifiers(KModifier.DATA)
                        .addSuperinterface(selfType)
                        .primaryConstructor(FunSpec.constructorBuilder().addParameter("value", valueType).build())
                        .addProperty(PropertySpec.builder("value", valueType).initializer("value").build())
                        .build()
                )
            }
        }
        if (hasValues) {
            b.addType(buildUnionWriter(selfType, subtypes))
        } else {
            // every subtype is a class with a writer of its own, the JSON processor builds a writer that dispatches by the subtype
            b.addAnnotation(Classes.jsonWriterAnnotation.asKt())
        }
        val ambiguity = unions.unionReaderAmbiguity(javaValueTypes)
        if (ambiguity == null) {
            b.addKdoc("%L without a discriminator: JSON is written by the actual subtype and read by the kind of the JSON value.", keyword)
            b.addType(buildUnionReader(selfType, subtypes, javaValueTypes))
            return b
        }
        b.addKdoc("%L without a discriminator: JSON is written by the actual subtype, a `JsonReader<%L>` is not generated and has to be provided by an application.", keyword, name)
        val subtypeReaders = subtypes.map { (subtype, writerFor) ->
            Unions.oneOfSubtypeReader(subtype.simpleNames.joinToString("."), if (subtype == writerFor) null else writerFor.toString())
        }
        b.addKdoc("\n\nAn own reader can be built from the readers of the subtypes:\n")
        for (subtypeReader in subtypeReaders) {
            b.addKdoc("- `%L`\n", subtypeReader)
        }
        unions.warnUnionWithoutReader(source, keyword, selfType.simpleNames.joinToString("."), subtypeReaders, ambiguity)
        return b
    }

    // writes a wrapped value as is, without an object around it, so the JSON is the same as the schema describes
    private fun buildUnionWriter(selfType: ClassName, subtypes: Map<ClassName, TypeName>): TypeSpec {
        val b = TypeSpec.classBuilder(selfType.simpleName + "JsonWriter")
            .addAnnotation(generated())
            .addAnnotation(Classes.defaultComponent.asKt())
            .addAnnotation(Classes.component.asKt())
            .addSuperinterface(Classes.jsonWriter.asKt().parameterizedBy(selfType))
        val constructor = FunSpec.constructorBuilder()
        val write = FunSpec.builder("write")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("_gen", Classes.jsonGenerator.asKt())
            .addParameter("_object", selfType.copy(nullable = true))
        write.beginControlFlow("when (_object)")
        write.addStatement("null -> _gen.writeNull()")
        for ((subtype, writerFor) in subtypes) {
            val writerName = subtype.simpleName.replaceFirstChar { it.lowercaseChar() } + "Writer"
            val writerType = Classes.jsonWriter.asKt().parameterizedBy(writerFor)
            constructor.addParameter(writerName, writerType)
            b.addProperty(PropertySpec.builder(writerName, writerType, KModifier.PRIVATE).initializer(writerName).build())
            write.addStatement("is %T -> this.%N.write(_gen, %L)", subtype, writerName, if (subtype == writerFor) "_object" else "_object.value")
        }
        write.endControlFlow()
        return b.primaryConstructor(constructor.build()).addFunction(write.build()).build()
    }

    // reads a subtype by the kind of the JSON value: every subtype is read from a kind of its own
    private fun buildUnionReader(selfType: ClassName, subtypes: Map<ClassName, TypeName>, javaValueTypes: Map<String, com.palantir.javapoet.TypeName>): TypeSpec {
        val jsonToken = ClassName("tools.jackson.core", "JsonToken")
        val streamReadException = ClassName("tools.jackson.core.exc", "StreamReadException")
        val b = TypeSpec.classBuilder(selfType.simpleName + "JsonReader")
            .addAnnotation(generated())
            .addAnnotation(Classes.defaultComponent.asKt())
            .addAnnotation(Classes.component.asKt())
            .addSuperinterface(Classes.jsonReader.asKt().parameterizedBy(selfType))
        val constructor = FunSpec.constructorBuilder()
        val read = FunSpec.builder("read")
            .addModifiers(KModifier.OVERRIDE)
            .addParameter("__parser", Classes.jsonParser.asKt())
            .returns(selfType.copy(nullable = true))
        val hasInteger = javaValueTypes.values.any { unions.jsonValueKind(it) == JsonValueKind.INTEGER }
        val expected = mutableListOf<String>()
        read.beginControlFlow("return when (val __token = __parser.currentToken())")
        read.addStatement("%T.VALUE_NULL -> null", jsonToken)
        for ((subtype, readerFor) in subtypes) {
            val readerName = subtype.simpleName.replaceFirstChar { it.lowercaseChar() } + "Reader"
            val readerType = Classes.jsonReader.asKt().parameterizedBy(readerFor)
            constructor.addParameter(readerName, readerType)
            b.addProperty(PropertySpec.builder(readerName, readerType, KModifier.PRIVATE).initializer(readerName).build())
            val tokens = Unions.jsonTokens(unions.jsonValueKind(javaValueTypes.getValue(subtype.simpleName))!!, hasInteger)
            expected.addAll(tokens)
            val condition = tokens.map { CodeBlock.of("%T.%L", jsonToken, it) }.joinToCode(", ")
            if (subtype == readerFor) {
                read.addStatement("%L -> this.%N.read(__parser)", condition, readerName)
            } else {
                read.addStatement("%L -> %T(this.%N.read(__parser)!!)", condition, subtype, readerName)
            }
        }
        read.addStatement("else -> throw %T(__parser, %S + __token)", streamReadException, "Expecting one of $expected tokens for ${selfType.simpleName}, got ")
        read.endControlFlow()
        return b.primaryConstructor(constructor.build()).addFunction(read.build()).build()
    }

    private fun multipleDiscriminatorFieldsError(model: CodegenModel, discriminatorFields: Set<String>): String {
        return """
            Invalid OpenAPI discriminator mapping for model `${model.classname}`.

            Kora supports one discriminator field per model hierarchy, but this model inherits multiple discriminator fields: $discriminatorFields.

            Fix: use a single discriminator property across the composed schema hierarchy.
        """.trimIndent()
    }

}
