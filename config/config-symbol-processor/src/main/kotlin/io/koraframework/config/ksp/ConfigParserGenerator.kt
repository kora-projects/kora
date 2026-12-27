package io.koraframework.config.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.*
import io.koraframework.config.ksp.ConfigUtils.ConfigField
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.Either
import io.koraframework.ksp.common.FieldFactory
import io.koraframework.ksp.common.JavaUtils.isRecord
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.internalIfNeeded
import io.koraframework.ksp.common.KspCommonUtils.toTypeName
import io.koraframework.ksp.common.exception.ProcessingError
import io.koraframework.ksp.common.generatedClassName

class ConfigParserGenerator(private val resolver: Resolver) {

    fun generateForInterface(codeGenerator: CodeGenerator, targetType: KSType, aggregating: Boolean = false): Either<Unit, List<ProcessingError>> {
        val element = targetType.declaration as KSClassDeclaration
        val f = ConfigUtils.parseFields(resolver, element)
        if (f is Either.Right) {
            return Either.right(f.value)
        }
        f as Either.Left

        val typeName = element.generatedClassName(ConfigClassNames.configValueMapper.simpleName)
        val typeBuilder = TypeSpec.classBuilder(typeName)
            .addSuperinterface(ConfigClassNames.configValueMapper.parameterizedBy(targetType.toTypeName()))
            .generated(ConfigParserGenerator::class)
            .internalIfNeeded(element)
            .addOriginatingKSFile(element)

        val fields = f.value
        val packageName = element.packageName.asString()
        val hasRequiredFields = fields.any { !it.hasDefault && !it.isNullable }
        val implClassName = ClassName(packageName, typeName, element.simpleName.asString() + "_Impl")
        if (readsDefaultsFromValues(element, fields)) {
            typeBuilder.addType(buildInterfaceValuesType(element, fields))
        } else {
            if (fields.isEmpty()) {
                typeBuilder.addProperty(
                    PropertySpec.builder("DEFAULTS", implClassName, KModifier.PRIVATE, KModifier.FINAL)
                        .initializer("%T", implClassName)
                        .build()
                )
            } else if (!hasRequiredFields) {
                val initializer = CodeBlock.builder().add("%T(", implClassName).indent()
                for (i in fields.indices) {
                    if (i > 0) {
                        initializer.add(",")
                    }
                    initializer.add("\nnull")
                }
                initializer.unindent().add("\n)")
                val defaultValue = PropertySpec.builder("DEFAULTS", implClassName, KModifier.PRIVATE, KModifier.FINAL)
                    .initializer(initializer.build())
                typeBuilder.addProperty(defaultValue.build())
            }
        }
        val constructor = buildConstructor(typeBuilder, targetType, fields)
        typeBuilder.primaryConstructor(constructor)
        typeBuilder.addFunction(buildExtractMethod(element, targetType.toTypeName(), implClassName, fields))
        val companion = TypeSpec.companionObjectBuilder()
            .generated(ConfigParserGenerator::class)

        for (field in fields) {
            companion.addProperty(
                PropertySpec.builder(
                    "_" + field.name + "_path",
                    ConfigClassNames.pathElementKey,
                    KModifier.PRIVATE,
                    KModifier.FINAL
                )
                    .initializer(CodeBlock.of("%T.get(%S)", ConfigClassNames.pathElement, field.name))
                    .build()
            )
            val parseFieldMethod = this.buildParseField(element, field)
            typeBuilder.addFunction(parseFieldMethod)
        }
        typeBuilder.addType(companion.build())
        this.buildConfigInterfaceImplementation(element, fields).let {
            typeBuilder.addType(it)
        }
        val file = FileSpec.get(packageName, typeBuilder.build())
        file.writeTo(codeGenerator, aggregating)
        return Either.left(Unit)
    }

    fun generateForDataClass(codeGenerator: CodeGenerator, targetType: KSType, aggregating: Boolean = false): Either<Unit, List<ProcessingError>> {
        val element = targetType.declaration as KSClassDeclaration
        val f = ConfigUtils.parseFields(resolver, element)
        if (f is Either.Right) {
            return Either.right(f.value)
        }
        f as Either.Left
        val typeName: String = element.generatedClassName(ConfigClassNames.configValueMapper.simpleName)
        val typeBuilder = TypeSpec.classBuilder(typeName)
            .addSuperinterface(ConfigClassNames.configValueMapper.parameterizedBy(targetType.toTypeName().copy(false)))
            .generated(ConfigParserGenerator::class)
            .internalIfNeeded(element)
            .addOriginatingKSFile(element)
        val fields = f.value
        val implClassName = element.toClassName()
        if (readsDefaultsFromValues(element, fields)) {
            typeBuilder.addType(buildDataClassValuesType(element, fields))
        }
        val constructor = buildConstructor(typeBuilder, targetType, fields)
        typeBuilder.primaryConstructor(constructor)
        typeBuilder.addFunction(buildExtractMethod(element, targetType.toTypeName(), implClassName, fields))
        val companion = TypeSpec.companionObjectBuilder()
            .generated(ConfigParserGenerator::class)

        for (field in fields) {
            companion.addProperty(
                PropertySpec.builder(
                    "_" + field.name + "_path",
                    ConfigClassNames.pathElementKey,
                    KModifier.PRIVATE,
                    KModifier.FINAL
                )
                    .initializer(CodeBlock.of("%T.get(%S)", ConfigClassNames.pathElement, field.name))
                    .build()
            )
            val parseFieldMethod = buildParseField(element, field)
            typeBuilder.addFunction(parseFieldMethod)
        }
        typeBuilder.addType(companion.build())
        val packageName = element.packageName.asString()
        val file = FileSpec.get(packageName, typeBuilder.build())
        file.writeTo(codeGenerator, aggregating)
        return Either.left(Unit)
    }

    fun generateForRecord(codeGenerator: CodeGenerator, targetType: KSType): Either<Unit, List<ProcessingError>> {
        val decl = targetType.declaration as KSClassDeclaration
        val f = ConfigUtils.parseFields(resolver, decl)
        if (f is Either.Right) {
            return Either.right(f.value)
        }
        f as Either.Left

        val typeName = decl.generatedClassName(ConfigClassNames.configValueMapper.simpleName)
        val typeBuilder = TypeSpec.classBuilder(typeName)
            .addSuperinterface(ConfigClassNames.configValueMapper.parameterizedBy(targetType.toTypeName().copy(false)))
            .generated(ConfigParserGenerator::class)
            .addOriginatingKSFile(decl)
        val fields = f.value

        val hasRequiredFields = fields.any { !it.hasDefault && !it.isNullable }
        val implClassName = decl.toClassName()
        if (!hasRequiredFields) {
            val initializer = CodeBlock.builder().add("%T(", implClassName).indent()
            for (i in fields.indices) {
                if (i > 0) {
                    initializer.add(",")
                }
                initializer.add("\nnull")
            }
            initializer.unindent().add("\n)")
        }
        val constructor = buildConstructor(typeBuilder, targetType, fields)
        typeBuilder.primaryConstructor(constructor)
        typeBuilder.addFunction(buildExtractMethod(decl, targetType.toTypeName(), implClassName, fields))
        val companion = TypeSpec.companionObjectBuilder()
            .generated(ConfigParserGenerator::class)

        for (field in fields) {
            companion.addProperty(
                PropertySpec.builder(
                    "_" + field.name + "_path",
                    ConfigClassNames.pathElementKey,
                    KModifier.PRIVATE,
                    KModifier.FINAL
                )
                    .initializer(CodeBlock.of("%T.get(%S)", ConfigClassNames.pathElement, field.name))
                    .build()
            )
            val parseFieldMethod = buildParseField(decl, field)
            typeBuilder.addFunction(parseFieldMethod)
        }
        typeBuilder.addType(companion.build())
        val packageName = decl.packageName.asString()
        val file = FileSpec.get(packageName, typeBuilder.build())
        file.writeTo(codeGenerator, true)
        return Either.left(Unit)
    }

    fun generateForPojo(codeGenerator: CodeGenerator, targetType: KSType): Either<Unit, List<ProcessingError>> {
        val decl = targetType.declaration as KSClassDeclaration
        val f = ConfigUtils.parseFields(resolver, decl)
        if (f is Either.Right) {
            return Either.right(f.value)
        }
        f as Either.Left

        val typeName = decl.generatedClassName(ConfigClassNames.configValueMapper.simpleName)
        val typeBuilder = TypeSpec.classBuilder(typeName)
            .addSuperinterface(ConfigClassNames.configValueMapper.parameterizedBy(targetType.toTypeName().copy(false)))
            .generated(ConfigParserGenerator::class)
            .addOriginatingKSFile(targetType.declaration)
        val fields = f.value

        val implClassName = decl.toClassName()
        val defaults = PropertySpec.builder("DEFAULTS", implClassName, KModifier.PRIVATE, KModifier.FINAL)
            .initializer(CodeBlock.of("%T()", implClassName))
        typeBuilder.addProperty(defaults.build())
        val constructor = buildConstructor(typeBuilder, targetType, fields)
        typeBuilder.primaryConstructor(constructor)
        typeBuilder.addFunction(buildExtractMethod(decl, targetType.toTypeName(), implClassName, fields))
        val companion = TypeSpec.companionObjectBuilder()
            .generated(ConfigParserGenerator::class)

        for (field in fields) {
            companion.addProperty(
                PropertySpec.builder(
                    "_" + field.name + "_path",
                    ConfigClassNames.pathElementKey,
                    KModifier.PRIVATE,
                    KModifier.FINAL
                )
                    .initializer(CodeBlock.of("%T.get(%S)", ConfigClassNames.pathElement, field.name))
                    .build()
            )
            val parseFieldMethod = buildParseField(decl, field)
            typeBuilder.addFunction(parseFieldMethod)
        }
        typeBuilder.addType(companion.build())
        val packageName = decl.packageName.asString()
        val file = FileSpec.get(packageName, typeBuilder.build())
        file.writeTo(codeGenerator, true)
        return Either.left(Unit)
    }

    private fun readsDefaultsFromValues(typeDecl: KSClassDeclaration, fields: List<ConfigField>): Boolean {
        val isDataClass = typeDecl.classKind == ClassKind.CLASS && typeDecl.modifiers.contains(Modifier.DATA)
        return (isDataClass || typeDecl.classKind == ClassKind.INTERFACE) && fields.any { it.hasDefault }
    }

    private fun valuesTypeName(typeDecl: KSClassDeclaration) = ClassName("", typeDecl.simpleName.asString() + "_Values")

    /**
     * Values of the config that is being mapped: every value is parsed or taken from its default once, on the first read,
     * so a default sees the same values as the user of the config.
     */
    private fun buildValuesType(typeDecl: KSClassDeclaration, fields: List<ConfigField>): TypeSpec.Builder {
        val values = TypeSpec.classBuilder(valuesTypeName(typeDecl))
            .addModifiers(KModifier.PRIVATE, KModifier.INNER)
            .primaryConstructor(FunSpec.constructorBuilder().addParameter("_config", ConfigClassNames.objectValue).build())
            .addProperty(PropertySpec.builder("_config", ConfigClassNames.objectValue, KModifier.PRIVATE).initializer("_config").build())
        for (field in fields) {
            val valueType = if (field.acceptsNull) field.typeName else field.typeName.copy(true)
            values.addProperty(PropertySpec.builder("_${field.name}_value", valueType, KModifier.PRIVATE).mutable().initializer("null").build())
            values.addProperty(PropertySpec.builder("_${field.name}_ready", BOOLEAN, KModifier.PRIVATE).mutable().initializer("false").build())
        }
        return values
    }

    private fun readValue(field: ConfigField): CodeBlock {
        val value = "_${field.name}_value"
        val ready = "_${field.name}_ready"
        val read = CodeBlock.builder().controlFlow("if (!this.%N)", ready) {
            addStatement("this.%N = %N(%L)", value, "parse_${field.name}", if (field.hasDefault) "this, this._config" else "this._config")
            addStatement("this.%N = true", ready)
        }
        if (field.acceptsNull) {
            read.addStatement("return this.%N", value)
        } else {
            read.addStatement("return this.%N as %T", value, field.typeName)
        }
        return read.build()
    }

    private fun buildInterfaceValuesType(typeDecl: KSClassDeclaration, fields: List<ConfigField>): TypeSpec {
        val values = buildValuesType(typeDecl, fields).addSuperinterface(typeDecl.toClassName())
        for (field in fields) {
            if (field.isVal) {
                val getter = FunSpec.getterBuilder().addCode(readValue(field)).build()
                values.addProperty(PropertySpec.builder(field.name, field.typeName, KModifier.OVERRIDE).getter(getter).build())
            } else {
                values.addFunction(FunSpec.builder(field.name).addModifiers(KModifier.OVERRIDE).returns(field.typeName).addCode(readValue(field)).build())
            }
            if (field.hasDefault) {
                values.addFunction(
                    FunSpec.builder("_${field.name}_default")
                        .returns(field.typeName)
                        .addStatement("return super.%N()", field.name)
                        .build()
                )
            }
        }
        return values.build()
    }

    /**
     * A constructor default can be read only from an instance created without that parameter, and creating it runs `init`.
     *
     * - when no later parameter is configured, all the remaining ones are omitted, and one instance has the defaults for all of them;
     * - when a later parameter is configured, only the one in question is omitted, so `init` sees all configured values.
     *
     * The second case needs a value for every other missing parameter. It comes from the instance with the required parameters only,
     * and that instance also has the right default for a parameter with no configured one before it.
     */
    private fun buildDataClassValuesType(typeDecl: KSClassDeclaration, fields: List<ConfigField>): TypeSpec {
        val className = typeDecl.toClassName()
        val (optional, required) = fields.partition { it.hasDefault }
        val values = buildValuesType(typeDecl, fields)

        fun value(field: ConfigField) = CodeBlock.of("%N = this.%N()", field.name, "_${field.name}_get")
        fun newInstance(arguments: List<CodeBlock>) = CodeBlock.of("%T(%L)", className, arguments.joinToCode(",\n"))

        for (field in fields) {
            values.addFunction(FunSpec.builder("_${field.name}_get").returns(field.typeName).addCode(readValue(field)).build())
        }
        values.addProperty(PropertySpec.builder("_remaining", className.copy(true), KModifier.PRIVATE).mutable().initializer("null").build())
        if (optional.size > 1) {
            val configured = optional.map { CodeBlock.of("_config.get(%N) !is %T.NullValue", "_${it.name}_path", ConfigClassNames.configValue) }
            values.addProperty(
                PropertySpec.builder("_configured", BOOLEAN_ARRAY, KModifier.PRIVATE)
                    .initializer("booleanArrayOf(%L)", configured.joinToCode(",\n"))
                    .build()
            )
            values.addFunction(
                FunSpec.builder("_configured_count")
                    .addModifiers(KModifier.PRIVATE)
                    .addParameter("from", INT)
                    .addParameter("to", INT)
                    .returns(INT)
                    .addStatement("var count = 0")
                    .controlFlow("for (i in from..<to)") {
                        addStatement("if (this._configured[i]) count++")
                    }
                    .addStatement("return count")
                    .build()
            )
            values.addProperty(PropertySpec.builder("_requiredOnly", className.copy(true), KModifier.PRIVATE).mutable().initializer("null").build())
            values.addFunction(
                FunSpec.builder("_requiredOnly_get")
                    .addModifiers(KModifier.PRIVATE)
                    .returns(className)
                    .addStatement("return this._requiredOnly ?: %L.also { this._requiredOnly = it }", newInstance(required.map(::value)))
                    .build()
            )
        }
        for (field in optional.drop(1)) {
            val getter = FunSpec.getterBuilder()
                .addStatement(
                    "return if (_config.get(%N) is %T.NullValue) this._requiredOnly_get().%N else this.%N()",
                    "_${field.name}_path", ConfigClassNames.configValue, field.name, "_${field.name}_get"
                )
                .build()
            values.addProperty(PropertySpec.builder("_${field.name}_later", field.typeName, KModifier.PRIVATE).getter(getter).build())
        }
        optional.forEachIndexed { i, field ->
            val known = required.plus(optional.take(i)).map(::value)
            val default = FunSpec.builder("_${field.name}_default").returns(field.typeName)
            if (i < optional.lastIndex) {
                val later = optional.drop(i + 1).map { CodeBlock.of("%N = this.%N", it.name, "_${it.name}_later") }
                default.addStatement("val configuredLater = this._configured_count(%L, %L)", i + 1, optional.size)
                default.controlFlow("if (configuredLater > 0)") {
                    controlFlow("if (configuredLater < %L && this._configured_count(0, %L) == 0)", later.size, i) {
                        addStatement("return this._requiredOnly_get().%N", field.name)
                    }
                    addStatement("return %L.%N", newInstance(known + later), field.name)
                }
            }
            default.addStatement("val remaining = this._remaining ?: %L.also { this._remaining = it }", newInstance(known))
            default.addStatement("return remaining.%N", field.name)
            values.addFunction(default.build())
        }
        return values.build()
    }

    private fun buildConstructor(parser: TypeSpec.Builder, targetType: KSType, fields: List<ConfigField>): FunSpec {
        val constructor = FunSpec.constructorBuilder();
        val fieldFactory = FieldFactory(parser, constructor, "parser")
        for (field in fields) {
            val isSupported = field.mapping == null && supportedTypes.containsKey(field.typeName)
            if (isSupported) {
                continue
            }
            val fieldParserType = ConfigClassNames.configValueMapper.parameterizedBy(field.typeName.copy(false))
            val constructorParameterName = fieldFactory.add(field.mapping, fieldParserType)
            val fieldParserName: String = field.name + "_parser"
            parser.addProperty(
                PropertySpec.builder(fieldParserName, fieldParserType, KModifier.PRIVATE)
                    .build()
            )
            constructor.addStatement("this.%N = %N", fieldParserName, constructorParameterName)
        }
        val typeDecl = targetType.declaration as KSClassDeclaration
        if (typeDecl.findAnnotation(ConfigClassNames.validAnnotation) != null) {
            val validatorType = ConfigClassNames.validator.parameterizedBy(targetType.toTypeName().copy(false))
            parser.addProperty(PropertySpec.builder("_validator", validatorType, KModifier.PRIVATE).build())
            constructor.addParameter("_validator", validatorType)
            constructor.addStatement("this.%N = %N", "_validator", "_validator")
        }
        return constructor.build()
    }

    private fun buildExtractMethod(typeDecl: KSClassDeclaration, typeName: TypeName, implClassName: ClassName, fields: List<ConfigUtils.ConfigField>): FunSpec {
        val rootParse = FunSpec.builder("map")
            .addModifiers(KModifier.OVERRIDE)
            .returns(typeName.copy(false))
        rootParse.addParameter("_sourceValue", ConfigClassNames.configValue.parameterizedBy(WildcardTypeName.producerOf(ANY)))
        val mapNullAsEmptyObject = typeDecl.findAnnotation(ConfigClassNames.configValueMapperAnnotation)
            ?.findValueNoDefault<Boolean>("mapNullAsEmptyObject")
            ?: true

        if (mapNullAsEmptyObject) {
            rootParse.addCode("val _config = ").controlFlow("if (_sourceValue is %T.NullValue)", ConfigClassNames.configValue) {
                addStatement("%T.ObjectValue(_sourceValue.origin(), mapOf())", ConfigClassNames.configValue)
                nextControlFlow("else")
                addStatement("_sourceValue.asObject()")
            }
        } else {
            rootParse.controlFlow("if (_sourceValue is %T.NullValue)", ConfigClassNames.configValue) {
                rootParse.addCode("return null")
                rootParse.returns(typeName.copy(true))
            }
        }
        val isPojo = typeDecl.classKind == ClassKind.CLASS && !typeDecl.modifiers.contains(Modifier.DATA) && !typeDecl.isRecord()
        val readsDefaultsFromValues = readsDefaultsFromValues(typeDecl, fields)
        if (readsDefaultsFromValues) {
            rootParse.addStatement("val _values = %T(_config)", valuesTypeName(typeDecl))
        }
        fun fieldValue(field: ConfigField, parseArguments: String) = if (readsDefaultsFromValues) {
            when {
                typeDecl.classKind != ClassKind.INTERFACE -> CodeBlock.of("_values.%N()", "_${field.name}_get")
                field.isVal -> CodeBlock.of("_values.%N", field.name)
                else -> CodeBlock.of("_values.%N()", field.name)
            }
        } else {
            CodeBlock.of("this.%N(%L)", "parse_${field.name}", parseArguments)
        }

        // Parse required fields first
        for (field in fields) {
            if (!field.hasDefault) {
                rootParse.addStatement("val %N = %L", field.name, fieldValue(field, "_config"))
            }
        }

        if (isPojo) {
            // todo generics?
            rootParse.addStatement("val _defaults = %T()", typeDecl.toTypeName())
        }

        for (field in fields) {
            if (field.hasDefault) {
                rootParse.addStatement("val %N = %L", field.name, fieldValue(field, "_defaults, _config"))
            }
        }
        if (typeDecl.classKind == ClassKind.CLASS && !typeDecl.modifiers.contains(Modifier.DATA) && !typeDecl.isRecord()) {
            rootParse.addStatement("val _result = %T()", implClassName)
            for (field in fields) {
                rootParse.addStatement("_result.%N = %N", field.name, field.name)
            }
            addValidation(rootParse, typeDecl)
            rootParse.addStatement("return _result")
        } else {
            rootParse.addCode("val _result = ")
            if (fields.isEmpty()) {
                rootParse.addStatement("%T", implClassName)
            } else {
                val returnCodeBlock = CodeBlock.builder()
                returnCodeBlock.add("%T(\n", implClassName)
                for (i in fields.indices) {
                    val field = fields[i]
                    if (i > 0) {
                        returnCodeBlock.add(",\n")
                    }
                    returnCodeBlock.add("  %N", field.name)
                }
                rootParse.addCode(returnCodeBlock.add("\n);\n").build())
            }
            addValidation(rootParse, typeDecl)
            rootParse.addStatement("return _result")
        }
        return rootParse.build()
    }

    private fun addValidation(builder: FunSpec.Builder, typeDecl: KSClassDeclaration) {
        if (typeDecl.findAnnotation(ConfigClassNames.validAnnotation) != null) {
            builder.addStatement("this.%N.validateAndThrow(_result)", "_validator")
        }
    }

    private fun buildParseField(typeDecl: KSClassDeclaration, field: ConfigField): FunSpec {
        val parse = FunSpec.builder("parse_" + field.name)
            .addModifiers(KModifier.PRIVATE)
            .returns(field.typeName)
        val defaultIsReadFromValues = readsDefaultsFromValues(typeDecl, listOf(field))
        if (defaultIsReadFromValues) {
            parse.addParameter("values", valuesTypeName(typeDecl))
        } else if (field.hasDefault) {
            parse.addParameter("defaults", typeDecl.toTypeName())
        }
        parse.addParameter("config", ConfigClassNames.objectValue)
        parse.addStatement("val value = config.get(%N)", "_${field.name}_path")

        val returnDefaultOrThrow = CodeBlock.builder().apply {
            if (defaultIsReadFromValues) {
                addStatement("return values.%N()", "_${field.name}_default")
            } else if (field.hasDefault) {
                addStatement("return defaults.%N", field.name)
            } else if (field.isNullable) {
                addStatement("return null")
            } else {
                addStatement("throw %T.missingValue(value)", ConfigClassNames.configValueException)
            }
        }.build()

        val isSupportedType = field.mapping == null && supportedTypes.containsKey(field.typeName)
        if (isSupportedType) {
            parse.controlFlow("if (value is %T.NullValue)", ConfigClassNames.configValue) {
                addCode(returnDefaultOrThrow)
            }
            parse.addStatement("return %L", this.parseSupportedType(field.typeName))
        } else if (field.isNullable) {
            parse.controlFlow("if (value is %T.NullValue)", ConfigClassNames.configValue) {
                addCode(returnDefaultOrThrow)
            }
            parse.addStatement("return %N.map(value)", "${field.name}_parser")
        } else {
            if (field.hasDefault) {
                parse.controlFlow("if (value is %T.NullValue)", ConfigClassNames.configValue) {
                    addCode(returnDefaultOrThrow)
                }
            }
            parse.addStatement("val parsed = %N.map(value)", "${field.name}_parser")
            parse.controlFlow("if (parsed == null)") {
                addStatement("throw %T.missingValueAfterParse(value)", ConfigClassNames.configValueException)
            }
            parse.addStatement("return parsed")
        }
        return parse.build()
    }

    private fun buildConfigInterfaceImplementation(typeDecl: KSClassDeclaration, fields: List<ConfigField>): TypeSpec {
        if (fields.isEmpty()) {
            return TypeSpec.objectBuilder(typeDecl.simpleName.asString() + "_Impl")
                .generated(ConfigParserGenerator::class)
                .addSuperinterface(typeDecl.toTypeName(listOf()))
                .build()
        }
        val b = TypeSpec.classBuilder(typeDecl.simpleName.asString() + "_Impl")
            .addModifiers(KModifier.DATA)
            .generated(ConfigParserGenerator::class)
            .addSuperinterface(typeDecl.toTypeName(listOf()))
        val constructor = FunSpec.constructorBuilder()
        for (field in fields) {
            constructor.addParameter(field.name, field.typeName)
            if (field.isVal) {
                b.addProperty(PropertySpec.builder(field.name, field.typeName, KModifier.OVERRIDE).initializer("%N", field.name).build())
            } else {
                b.addProperty(PropertySpec.builder(field.name, field.typeName, KModifier.PRIVATE).initializer("%N", field.name).build())
            }
            if (!field.isVal) {
                b.addFunction(
                    FunSpec.builder(field.name)
                        .addModifiers(KModifier.OVERRIDE)
                        .returns(field.typeName)
                        .addStatement("return this.%N", field.name)
                        .build()
                )
            }
        }
        if (fields.any { it.typeName is ParameterizedTypeName && it.typeName.rawType == ARRAY || it.typeName is ClassName && it.typeName.packageName == "kotlin" && it.typeName.simpleName.endsWith("Array") }) {
            val equals = FunSpec.builder("equals")
                .addModifiers(KModifier.OVERRIDE)
                .returns(BOOLEAN)
                .addParameter("that", ANY.copy(true))
                .addCode("return this === that || that is %T\n", typeDecl.toTypeName())
            for (field in fields) {
                if (field.typeName is ParameterizedTypeName && field.typeName.rawType == ARRAY || field.typeName is ClassName && field.typeName.packageName == "kotlin" && field.typeName.simpleName.endsWith(
                        "Array"
                    )
                ) {
                    equals.addCode("  && this.%N.contentEquals(that.%N())\n", field.name, field.name)
                } else {
                    equals.addCode("  && this.%N == that.%N()\n", field.name, field.name)
                }
            }
            equals.addCode("  ;\n")
            b.addFunction(equals.build())

        }
        return b.primaryConstructor(constructor.build()).build()
    }


    private val supportedTypes = mapOf(
        INT to CodeBlock.of("value.asNumber().toInt()"),
        INT.copy(true) to CodeBlock.of("value.asNumber().toInt()"),
        LONG to CodeBlock.of("value.asNumber().toLong()"),
        LONG.copy(true) to CodeBlock.of("value.asNumber().toLong()"),
        DOUBLE to CodeBlock.of("value.asNumber().toDouble()"),
        DOUBLE.copy(true) to CodeBlock.of("value.asNumber().toDouble()"),
        BOOLEAN to CodeBlock.of("value.asBoolean()"),
        BOOLEAN.copy(true) to CodeBlock.of("value.asBoolean()"),
        STRING to CodeBlock.of("value.asString()"),
        STRING.copy(true) to CodeBlock.of("value.asString()")
    )

    private fun parseSupportedType(typeName: TypeName): CodeBlock {
        return supportedTypes[typeName]!!
    }
}
