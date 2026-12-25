package io.koraframework.openapi.generator.kotlingen

import com.palantir.javapoet.ArrayTypeName
import com.palantir.javapoet.ParameterizedTypeName
import com.palantir.javapoet.TypeVariableName
import com.palantir.javapoet.WildcardTypeName
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import io.koraframework.openapi.generator.AbstractGenerator
import io.koraframework.openapi.generator.CodegenParams
import io.koraframework.openapi.generator.KoraCodegen
import org.apache.commons.lang3.StringUtils
import org.openapitools.codegen.CodegenModel
import org.openapitools.codegen.CodegenOperation
import org.openapitools.codegen.CodegenParameter
import org.openapitools.codegen.CodegenProperty
import org.openapitools.codegen.IJsonSchemaValidationProperties
import org.openapitools.codegen.model.OperationsMap
import org.slf4j.Logger
import org.slf4j.LoggerFactory


abstract class AbstractKotlinGenerator<C : Any> : AbstractGenerator<C, FileSpec>() {
    protected fun buildAdditionalMethodAnnotations(ctx: OperationsMap, operation: CodegenOperation): List<AnnotationSpec> {
        val configPath = if (params.codegenMode.isClient) {
            clientConfigPath(ctx["classname"].toString())
        } else {
            serverConfigPath(ctx["classname"].toString() + "Controller")
        }
        val result = mutableListOf<AnnotationSpec>()
        for (extension in resolveExtensions(ctx, operation)) {
            result.addAnnotations(extension.additionalMethodAnnotations(), configPath)
        }
        return result
    }

    protected fun buildAdditionalModelTypeAnnotations(): List<AnnotationSpec> {
        val result = mutableListOf<AnnotationSpec>()
        params.extensions.global()?.let {
            result.addAnnotations(it.additionalTypeAnnotations(), null)
            result.addAnnotations(it.additionalModelTypeAnnotations(), null)
        }
        return result
    }

    protected fun buildAdditionalEnumTypeAnnotations(): List<AnnotationSpec> {
        val result = mutableListOf<AnnotationSpec>()
        params.extensions.global()?.let {
            result.addAnnotations(it.additionalTypeAnnotations(), null)
            result.addAnnotations(it.additionalEnumTypeAnnotations(), null)
        }
        return result
    }

    protected fun buildImplicitHeaders(operation: CodegenOperation) = operation.implicitHeadersParams.orEmpty().asSequence()
        .map {
            AnnotationSpec.builder(ClassName("io.swagger.v3.oas.annotations", "Parameter"))
                .addMember("name = %S", it.baseName)
                .addMember("description = %S", it.description ?: "")
                .addMember("required = %L", it.required)
                .addMember("%N = %T.HEADER", "in", ClassName("io.swagger.v3.oas.annotations.enums", "ParameterIn"))
                .build()
        }
        .toList()

    protected fun buildRouteAnnotation(operation: CodegenOperation) = AnnotationSpec.builder(Classes.httpRoute.asKt())
        .addMember("method = %S", operation.httpMethod)
        .addMember("path = %S", operation.path)
        .build()

    protected fun moduleWithLogger(className: ClassName) = TypeSpec.interfaceBuilder(className)
        .addAnnotation(generated())
        .addAnnotation(Classes.module.asKt())
        .addType(
            TypeSpec.companionObjectBuilder()
                .addProperty(
                    PropertySpec.builder("log", Logger::class.asClassName())
                        .initializer("%T.getLogger(%T::class.java)", LoggerFactory::class.asClassName(), className)
                        .build()
                )
                .build()
        )

    protected fun buildOperationParameters(ctx: OperationsMap, operation: CodegenOperation): List<ParameterSpec> {
        val parameters = declaredParameters(operation).map { buildParameter(ctx, operation, it) }
        return if (operation.hasFormParams) parameters + buildFormParameter(ctx, operation) else parameters
    }

    protected fun buildFormParameter(ctx: OperationsMap, operation: CodegenOperation): ParameterSpec {
        val isClient = params.codegenMode.isClient
        val classname = ctx["classname"].toString()
        val type = ClassName(apiPackage, if (isClient) classname else "${classname}Controller", capitalize(operation.operationId) + "FormParam")
        val mapper = ClassName(
            apiPackage, classname + (if (isClient) "ClientRequestMappers" else "ServerRequestMappers"), capitalize(operation.operationId) + "FormParamRequestMapper"
        )
        return ParameterSpec.builder("form", type)
            .addAnnotation(
                AnnotationSpec.builder(Classes.mapping.asKt())
                    .addMember("value = %T::class", mapper)
                    .build()
            )
            .build()
    }

    protected fun buildFormParamsRecords(ctx: OperationsMap, validate: Boolean = false): List<TypeSpec> =
        ctx.operations.operation.filter { it.hasFormParams }.map { buildFormParamsRecord(ctx, it, validate) }

    private fun buildFormParamsRecord(ctx: OperationsMap, operation: CodegenOperation, validate: Boolean): TypeSpec {
        val t = TypeSpec.classBuilder(StringUtils.capitalize(operation.operationId) + "FormParam")
            .addModifiers(KModifier.DATA)
            .addAnnotation(generated())
        if (validate) {
            t.addAnnotation(Classes.valid.asKt())
        }
        val b = FunSpec.constructorBuilder()
        for (formParam in operation.formParams) {
            var type = if (formParam.isFile)
                (if (formParam.isArray) LIST.parameterizedBy(Classes.formPart.asKt()) else Classes.formPart.asKt())
            else
                asType(ctx, operation, formParam).asKt()
            if (!formParam.required) {
                type = type.copy(nullable = true)
            }
            if (validate && !formParam.isFile) {
                type = withItemsValidation(type, formParam, "operation `${operation.operationId}`")
            }
            val p = ParameterSpec.builder(formParam.paramName, type)
            if (formParam.description != null) {
                p.addKdoc("%L ", formParam.description)
            }
            if (formParam.required) {
                p.addKdoc("(required)")
            } else if (formParam.defaultValue != null) {
                p.defaultValue("%L", formParam.defaultValue)
                p.addKdoc("(optional, default to %L)", formParam.defaultValue)
            } else {
                p.addKdoc("(optional)")
            }
            if (validate && !formParam.isFile) {
                getValidation(formParam, "operation `${operation.operationId}`").forEach { p.addAnnotation(it.toBuilder().useSiteTarget(AnnotationSpec.UseSiteTarget.FIELD).build()) }
            }
            b.addParameter(p.build())
            t.addProperty(PropertySpec.builder(formParam.paramName, type).initializer(formParam.paramName).build())
        }

        return t
            .primaryConstructor(b.build())
            .build()
    }

    protected fun generated() = AnnotationSpec.builder(Classes.generated.asKt()).addMember("%S", this::class.java.getCanonicalName()).build()

    protected fun securityTagAnnotation(securityTagName: String, useSiteTarget: AnnotationSpec.UseSiteTarget? = null): AnnotationSpec {
        return AnnotationSpec.builder(Classes.tag.asKt())
            .useSiteTarget(useSiteTarget)
            .addMember("value = %T.%N::class", ClassName(apiPackage, "ApiSecurity"), securityTagName)
            .build()
    }

    // the type a property of a form object is converted from or to: the element type of an array, the nested class of an inline enum
    protected fun formObjectPropertyValueType(model: CodegenModel, property: CodegenProperty): TypeName {
        val value = if (property.isArray) property.items else property
        val inlineEnum = inlineEnum(model, property)
        if (inlineEnum != null) {
            return ClassName(modelPackage, inlineEnum.owner.classname, inlineEnum.source().enumName)
        }
        return asType(value).asKt().copy(nullable = false, annotations = emptyList())
    }

    protected fun formObjectConverterName(p: CodegenParameter, property: CodegenProperty): String =
        p.paramName + capitalize(property.name) + "Converter"

    protected fun formPartTagAnnotation(tag: String, useSiteTarget: AnnotationSpec.UseSiteTarget? = null): AnnotationSpec {
        return AnnotationSpec.builder(Classes.tag.asKt())
            .useSiteTarget(useSiteTarget)
            .addMember("value = %T.%N::class", ClassName(apiPackage, io.koraframework.openapi.generator.javagen.FormPartsModuleGenerator.CLASS_NAME), tag)
            .build()
    }

    protected fun buildInterceptors(ctx: OperationsMap, operation: CodegenOperation, defaultInterceptorType: ClassName): List<AnnotationSpec> {
        val result = mutableListOf<AnnotationSpec>()
        for (extension in resolveExtensions(ctx, operation)) {
            if (extension.interceptorType() == null && extension.interceptorTag().isEmpty()) {
                continue
            }
            val type = extension.interceptorType()
                ?.let { com.palantir.javapoet.ClassName.bestGuess(it).asKt() }
                ?: defaultInterceptorType
            if (extension.interceptorTag().isEmpty()) {
                result.add(
                    AnnotationSpec.builder(Classes.interceptWith.asKt())
                        .addMember("value = %T::class", type)
                        .build()
                )
            } else {
                for (interceptorTag in extension.interceptorTag()) {
                    result.add(
                        AnnotationSpec.builder(Classes.interceptWith.asKt())
                            .addMember("value = %T::class", type)
                            .addMember("tag = %T::class", com.palantir.javapoet.ClassName.bestGuess(interceptorTag).asKt())
                            .build()
                    )
                }
            }
        }
        return result
    }

    protected fun resolveExtensions(ctx: OperationsMap, operation: CodegenOperation): List<CodegenParams.GeneratorExtension> {
        val result = mutableListOf<CodegenParams.GeneratorExtension>()
        params.extensions.global()?.let(result::add)
        params.extensions.tags()[ctx["baseName"].toString()]?.let(result::add)
        params.extensions.operations()[operation.operationId]?.let(result::add)
        return result
    }

    private fun MutableList<AnnotationSpec>.addAnnotations(annotations: List<String>, configPath: String?) {
        for (annotation in annotations) {
            if (annotation.isNotBlank()) {
                add(parseAnnotation(annotation, configPath))
            }
        }
    }

    private fun parseAnnotation(annotation: String, configPath: String?): AnnotationSpec {
        var value = configPath?.let { annotation.replace("%{configPath}", it) } ?: annotation
        value = value.trim()
        if (value.startsWith("@")) {
            value = value.substring(1)
        }
        val argumentsStart = value.indexOf('(')
        if (argumentsStart < 0) {
            return AnnotationSpec.builder(com.palantir.javapoet.ClassName.bestGuess(value).asKt()).build()
        }
        val type = value.substring(0, argumentsStart).trim()
        val arguments = value.substring(argumentsStart + 1, value.lastIndexOf(')')).trim()
        val builder = AnnotationSpec.builder(com.palantir.javapoet.ClassName.bestGuess(type).asKt())
        if (arguments.isNotBlank()) {
            for (argument in splitAnnotationArguments(arguments)) {
                val eq = argument.indexOf('=')
                if (eq < 0) {
                    builder.addMember("%L", argument.trim())
                } else {
                    builder.addMember("%N = %L", argument.substring(0, eq).trim(), argument.substring(eq + 1).trim())
                }
            }
        }
        return builder.build()
    }

    private fun splitAnnotationArguments(arguments: String): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        var depth = 0
        var inString = false
        for (i in arguments.indices) {
            val c = arguments[i]
            if (c == '"' && (i == 0 || arguments[i - 1] != '\\')) {
                inString = !inString
            } else if (!inString && (c == '(' || c == '{' || c == '[')) {
                depth++
            } else if (!inString && (c == ')' || c == '}' || c == ']')) {
                depth--
            } else if (!inString && depth == 0 && c == ',') {
                result.add(arguments.substring(start, i))
                start = i + 1
            }
        }
        result.add(arguments.substring(start))
        return result
    }

    private fun clientConfigPath(clientName: String): String? {
        params.clientConfigPrefix?.takeIf { it.isNotBlank() }?.let {
            return it + "." + StringUtils.uncapitalize(clientName)
        }
        return params.clientConfig
    }

    private fun serverConfigPath(controllerTypeName: String): String {
        return params.serverConfigPrefix.replace("%{ControllerTypeNameInCamelCase}", StringUtils.uncapitalize(controllerTypeName))
    }


    protected fun buildParameter(ctx: OperationsMap, operation: CodegenOperation, param: CodegenParameter): ParameterSpec {
        var type = asType(ctx, operation, param).asKt()
        if (!param.required) {
            type = type.copy(nullable = true)
        }
        require(!param.isFormParam) { "Form parameters should be handled separately" }
        if (params.codegenMode.isServer && params.enableValidation) {
            type = withItemsValidation(type, param, "operation `${operation.operationId}`")
        }
        val b = ParameterSpec.builder(param.paramName, type)
        when {
            param.isQueryParam -> b.addAnnotation(
                AnnotationSpec.builder(Classes.query.asKt())
                    .addMember("value = %S", param.baseName)
                    .build()
            )

            param.isPathParam -> b.addAnnotation(
                AnnotationSpec.builder(Classes.path.asKt())
                    .addMember("value = %S", param.baseName)
                    .build()
            )

            param.isHeaderParam -> b.addAnnotation(
                AnnotationSpec.builder(Classes.header.asKt())
                    .addMember("value = %S", param.baseName)
                    .build()
            )

            param.isCookieParam -> b.addAnnotation(
                AnnotationSpec.builder(Classes.cookie.asKt())
                    .addMember("value = %S", param.baseName)
                    .build()
            )

            param.isBodyParam && KoraCodegen.isContentJson(param) && requiresJsonMapper(param) -> b.addAnnotation(
                AnnotationSpec.builder(Classes.json.asKt())
                    .build()
            )

            param.isBodyParam && params.codegenMode.isClient && customBodyContentType(param) != null -> {
                val mapper = ClassName(apiPackage, ctx["classname"].toString() + "ClientRequestMappers", capitalize(operation.operationId) + "BodyParamRequestMapper")
                b.addAnnotation(
                    AnnotationSpec.builder(Classes.mapping.asKt())
                        .addMember("value = %T::class", mapper)
                        .build()
                )
            }
        }
        if (params.codegenMode.isServer && params.enableValidation) {
            b.addAnnotations(getValidation(param, "operation `${operation.operationId}`"))
        }
        if (params.codegenMode.isClient) {
            if (!param.required) {
                if (param.defaultValue == null) {
                    b.defaultValue("null")
                } else {
                    b.defaultValue("%L", param.defaultValue)
                }
            }
        }
        return b.build()
    }


    /**
     * Puts the constraints of array items and map values on the type arguments, like `List<@Size(max = 5) String>`
     */
    protected fun withItemsValidation(type: TypeName, variable: IJsonSchemaValidationProperties, owner: String): TypeName {
        val items = variable.items ?: return type
        if (type !is com.squareup.kotlinpoet.ParameterizedTypeName) {
            return type
        }
        val typeArguments = type.typeArguments.toMutableList()
        if (type.rawType == Classes.jsonNullable.asKt()) {
            typeArguments[0] = withItemsValidation(typeArguments[0], variable, owner)
        } else if (variable.isArray || variable.isMap) {
            var itemType = withItemsValidation(typeArguments.last(), items, owner)
            // models are validated by @Valid of the container itself
            val itemValidation = getValidation(items, owner).filter { it.typeName != Classes.valid.asKt() }
            if (itemValidation.isNotEmpty()) {
                itemType = itemType.copy(annotations = itemType.annotations + itemValidation)
            }
            typeArguments[typeArguments.lastIndex] = itemType
        } else {
            return type
        }
        return type.rawType.parameterizedBy(typeArguments).copy(nullable = type.isNullable, annotations = type.annotations)
    }

    protected fun getValidation(variable: IJsonSchemaValidationProperties, owner: String): List<AnnotationSpec> {
        val result = ArrayList<AnnotationSpec>(2)
        warnIgnoredStringValidation(variable, owner)
        if (variable.minimum != null || variable.maximum != null) {
            result += singleBoundValidation(variable) ?: AnnotationSpec.builder(Classes.range.asKt())
                .addMember("from = %L", rangeBound(variable, variable.minimum, true))
                .addMember("to = %L", rangeBound(variable, variable.maximum, false))
                .addMember(
                    "boundary = %T.%L_%L",
                    Classes.boundary.asKt(),
                    if (variable.exclusiveMinimum) "EXCLUSIVE" else "INCLUSIVE",
                    if (variable.exclusiveMaximum) "EXCLUSIVE" else "INCLUSIVE"
                )
                .build()
        }
        if ((variable.minLength != null || variable.maxLength != null) && isValidatedAsString(variable)) {
            result += AnnotationSpec.builder(Classes.size.asKt()).apply {
                variable.minLength?.let { addMember("min = %L", it) }
                if (variable.maxLength != null) addMember("max = %L", variable.maxLength) else addMember("max = %T.MAX_VALUE", INT)
            }.build()
        }
        if (variable.maxItems != null || variable.minItems != null) {
            result += AnnotationSpec.builder(Classes.size.asKt()).apply {
                variable.minItems?.let { addMember("min = %L", it) }
                if (variable.maxItems != null) addMember("max = %L", variable.maxItems) else addMember("max = %T.MAX_VALUE", INT)
            }.build()
        }
        if (variable.pattern != null && isValidatedAsString(variable)) {
            result += AnnotationSpec.builder(Classes.pattern.asKt())
                .addMember("value = %S", variable.pattern)
                .build()
        }
        if (variable.isModel || hasModelItems(variable)) {
            result += AnnotationSpec.builder(Classes.valid.asKt()).build()
        }
        return result
    }

    private fun rangeBound(variable: IJsonSchemaValidationProperties, bound: String?, lower: Boolean): CodeBlock = when {
        bound != null && !bound.contains(".") -> CodeBlock.of("%L.0", bound)
        bound != null -> CodeBlock.of("%L", bound)
        variable.isLong -> CodeBlock.of("%L.0", if (lower) Long.MIN_VALUE else Long.MAX_VALUE)
        variable.isInteger -> CodeBlock.of("%L.0", if (lower) Int.MIN_VALUE else Int.MAX_VALUE)
        variable.isDouble || variable.isFloat || isBigNumber(variable) -> if (lower) CodeBlock.of("-%T.MAX_VALUE", DOUBLE) else CodeBlock.of("%T.MAX_VALUE", DOUBLE)
        else -> throw IllegalArgumentException(invalidNumericValidationTypeError(variable))
    }

    private fun isBigNumber(variable: IJsonSchemaValidationProperties): Boolean {
        val dataType = variable.dataType ?: return false
        return dataType.endsWith("BigDecimal") || dataType.endsWith("BigInteger")
    }

    private fun singleBoundValidation(variable: IJsonSchemaValidationProperties): AnnotationSpec? {
        if (!(variable.isInteger || variable.isLong || isBigNumber(variable)) || (variable.minimum != null) == (variable.maximum != null)) return null
        return try {
            if (variable.minimum != null) {
                var value = variable.minimum.toBigDecimal().longValueExact()
                if (variable.exclusiveMinimum) {
                    if (value == 0L) return AnnotationSpec.builder(Classes.positive.asKt()).build()
                    value = Math.incrementExact(value)
                } else if (value == 0L) {
                    return AnnotationSpec.builder(Classes.positiveOrZero.asKt()).build()
                }
                AnnotationSpec.builder(Classes.min.asKt()).addMember("value = %LL", value).build()
            } else {
                var value = variable.maximum.toBigDecimal().longValueExact()
                if (variable.exclusiveMaximum) {
                    if (value == 0L) return AnnotationSpec.builder(Classes.negative.asKt()).build()
                    value = Math.decrementExact(value)
                } else if (value == 0L) {
                    return AnnotationSpec.builder(Classes.negativeOrZero.asKt()).build()
                }
                AnnotationSpec.builder(Classes.max.asKt()).addMember("value = %LL", value).build()
            }
        } catch (_: ArithmeticException) {
            null
        }
    }


    protected fun buildFunctionKdoc(ctx: OperationsMap, operation: CodegenOperation): CodeBlock {
        val b = CodeBlock.builder()
        b.add("%L %L", operation.httpMethod, operation.path)
        if (operation.summary != null) {
            b.add(" : %L", operation.summary)
        }
        b.add("\n")
        if (operation.notes != null) {
            b.add("%L\n", operation.notes)
        }
        for (param in operation.allParams) {
            if (!param.isFormParam) {
                b.add("@param %L ", param.paramName)
                if (param.description != null) {
                    b.add("%L", param.description.trim { it <= ' ' })
                } else {
                    b.add("%L", param.baseName)
                }
                if (param.required) {
                    b.add(" (required)")
                } else {
                    b.add(" (optional")
                    if (param.defaultValue != null) {
                        b.add(", default to %L", param.defaultValue.trim { it <= ' ' })
                    }
                    b.add(")")
                }
                b.add("\n")
            }
        }
        if (operation.isDeprecated) {
            b.add("@deprecated\n")
        }
        if (operation.responses.isNotEmpty()) {
            b.add("@return ")
            for ((index, response) in operation.responses.withIndex()) {
                if (index > 0) {
                    b.add("\n        ")
                }
                b.add("%L (status code %L)", response.message ?: "", if (response.isDefault) "default" else response.code)
            }
            b.add("\n")
        }
        if (operation.externalDocs != null) {
            b.add("@see <a href=\"%L\">%L Documentation</a>", operation.externalDocs.url, operation.summary)
        }
        return b.build()
    }

    protected fun com.palantir.javapoet.ClassName.asKt() = when (this) {
        com.palantir.javapoet.ClassName.get("java.util", "List") -> List::class.asClassName()
        com.palantir.javapoet.ClassName.get("java.util", "Map") -> Map::class.asClassName()
        com.palantir.javapoet.ClassName.get("java.util", "Set") -> Set::class.asClassName()
        com.palantir.javapoet.ClassName.get("java.lang", "String") -> String::class.asClassName()
        com.palantir.javapoet.ClassName.get("java.lang", "Object") -> ANY
        com.palantir.javapoet.ClassName.get("java.math", "BigDecimal") -> java.math.BigDecimal::class.asClassName()
        com.palantir.javapoet.ClassName.get("io.koraframework.http.common.body", "HttpBodyInput") -> ClassName("io.koraframework.http.common.body", "HttpBodyInput")
        com.palantir.javapoet.ClassName.get("io.koraframework.http.common.body", "HttpBodyOutput") -> ClassName("io.koraframework.http.common.body", "HttpBodyOutput")
        com.palantir.javapoet.ClassName.get("io.koraframework.http.client.common.exception", "HttpClientResponseException") -> ClassName("io.koraframework.http.client.common.exception", "HttpClientResponseException")
        com.palantir.javapoet.TypeName.INT.box() -> INT
        com.palantir.javapoet.TypeName.LONG.box() -> LONG
        com.palantir.javapoet.TypeName.SHORT.box() -> SHORT
        com.palantir.javapoet.TypeName.BYTE.box() -> BYTE
        com.palantir.javapoet.TypeName.DOUBLE.box() -> DOUBLE
        com.palantir.javapoet.TypeName.FLOAT.box() -> FLOAT
        com.palantir.javapoet.TypeName.BOOLEAN.box() -> BOOLEAN
        else -> ClassName(packageName(), simpleNames())
    }

    protected fun com.palantir.javapoet.TypeName.asKt(): TypeName = when (this) {
        is com.palantir.javapoet.ClassName -> asKt()
        ArrayTypeName.of(com.palantir.javapoet.TypeName.BYTE) -> BYTE_ARRAY
        is ArrayTypeName -> ARRAY.parameterizedBy(componentType().asKt())
        is ParameterizedTypeName -> rawType().asKt().parameterizedBy(typeArguments().map { it.asKt() })
        is TypeVariableName -> com.squareup.kotlinpoet.TypeVariableName(this.name(), bounds().map { it.asKt() })
        is WildcardTypeName -> when {
            this.lowerBounds() != null -> com.squareup.kotlinpoet.WildcardTypeName.consumerOf(this.lowerBounds().first().asKt())
            this.upperBounds() != null -> com.squareup.kotlinpoet.WildcardTypeName.producerOf(this.lowerBounds().first().asKt())
            else -> STAR
        }

        com.palantir.javapoet.TypeName.INT -> INT
        com.palantir.javapoet.TypeName.LONG -> LONG
        com.palantir.javapoet.TypeName.DOUBLE -> DOUBLE
        com.palantir.javapoet.TypeName.FLOAT -> FLOAT
        com.palantir.javapoet.TypeName.BOOLEAN -> BOOLEAN
        com.palantir.javapoet.TypeName.BYTE -> BYTE
        else -> {
            throw IllegalArgumentException(unsupportedKotlinTypeMappingError(this))
        }
    }

    protected fun jsonAnnotation(useSiteTarget: AnnotationSpec.UseSiteTarget? = null) = AnnotationSpec.builder(Classes.json.asKt()).useSiteTarget(useSiteTarget).build()

    private fun invalidNumericValidationTypeError(variable: IJsonSchemaValidationProperties): String {
        return """
            Invalid OpenAPI numeric validation schema.

            Schema declares `minimum` or `maximum`, but generated type is not a supported numeric type.
            Schema dataType: `${variable.dataType}`
            Schema format: `${variable.format}`

            Fix: use numeric schema type/format for min/max constraints, or remove `minimum` / `maximum`.
        """.trimIndent()
    }

    private fun unsupportedKotlinTypeMappingError(typeName: com.palantir.javapoet.TypeName): String {
        return """
            Kora internal error: unsupported JavaPoet-to-KotlinPoet type mapping for `$typeName`.

            The OpenAPI Kotlin generator received a Java type it does not know how to convert.
            Please report this with the OpenAPI schema that generated this type.
        """.trimIndent()
    }

}
