package io.koraframework.logging.symbol.processor

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.squareup.kotlinpoet.ARRAY
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.ITERABLE
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MUTABLE_COLLECTION
import com.squareup.kotlinpoet.MUTABLE_ITERABLE
import com.squareup.kotlinpoet.MUTABLE_LIST
import com.squareup.kotlinpoet.MUTABLE_MAP
import com.squareup.kotlinpoet.MUTABLE_SET
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.BaseSymbolProcessor
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.CommonClassNames.isCollection
import io.koraframework.ksp.common.CommonClassNames.isMap
import io.koraframework.ksp.common.KspCommonUtils
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.expandAlias
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.getNameConverter
import io.koraframework.ksp.common.generatedClassName
import io.koraframework.ksp.common.isJavaRecord

class MaskingRulesSymbolProcessor(
    environment: SymbolProcessorEnvironment
) : BaseSymbolProcessor(environment) {

    private val processed = HashSet<String>()
    private val codeGenerator: CodeGenerator = environment.codeGenerator

    override fun processRound(resolver: Resolver): List<KSAnnotated> {
        val delayed = ArrayList<KSAnnotated>()
        for (symbol in resolver.getSymbolsWithAnnotation(LoggingTypes.mask.canonicalName)) {
            if (!symbol.validateAll()) {
                delayed.add(symbol)
                continue
            }
            if (symbol !is KSClassDeclaration) {
                continue
            }
            if (symbol.modifiers.contains(Modifier.ABSTRACT)) {
                kspLogger.error("Abstract classes can't be annotated with @Mask", symbol)
                continue
            }
            if (!processed.add(symbol.qualifiedName!!.asString())) {
                continue
            }
            MaskingRulesGenerator(resolver, codeGenerator, kspLogger).generate(symbol)
        }
        return delayed
    }
}

private class MaskingRulesGenerator(
    private val resolver: Resolver,
    private val codeGenerator: CodeGenerator,
    private val kspLogger: KSPLogger
) {
    fun generate(root: KSClassDeclaration) {
        val packageName = root.packageName.asString()
        val className = root.generatedClassName("MaskingRulesModule")
        if (resolver.getClassDeclarationByName(resolver.getKSNameFromString("$packageName.$className")) != null) {
            return
        }

        val ruleSet = MaskingRuleSet(maskingFull())
        visit(root.asStarProjectedType(), emptyList(), HashSet(), false, ruleSet)
        val rules = ruleSet.rules()
        val strategies = strategies(rules)

        val factoryMethod = FunSpec.builder(root.simpleName.asString().replaceFirstChar { it.lowercase() } + "MaskingRules")
            .addModifiers(KModifier.PUBLIC)
            .addAnnotation(CommonClassNames.defaultComponent)
            .returns(LoggingTypes.maskingRules.parameterizedBy(root.toClassName()))
        for (strategy in strategies.values) {
            factoryMethod.addParameter(strategy.parameterName, strategy.type.toClassName())
        }
        factoryMethod.addCode(rulesCode(root, rules, strategies))

        val type = TypeSpec.interfaceBuilder(className)
            .addModifiers(KModifier.PUBLIC)
            .addAnnotation(CommonClassNames.module)
            .generated(MaskingRulesGenerator::class)
            .addOriginatingKSFile(root)
            .addFunction(factoryMethod.build())
            .build()

        FileSpec.builder(packageName, className)
            .addType(type)
            .build()
            .writeTo(codeGenerator = codeGenerator, aggregating = false)
    }

    private fun rulesCode(root: KSClassDeclaration, rules: List<MaskingRule>, strategies: Map<String, StrategyMeta>): CodeBlock {
        val code = CodeBlock.builder().addStatement("val rules = %T.builder(%T::class.java)", LoggingTypes.maskingRules, root.toClassName())
        for (rule in rules) {
            val strategy = strategies[rule.strategy.qualifiedName!!.asString()]!!
            code.addStatement("rules.mask(%S, %N)", rule.path.joinToString("."), strategy.parameterName)
        }
        return code.addStatement("return rules.build()").build()
    }

    private fun strategies(rules: List<MaskingRule>): Map<String, StrategyMeta> {
        val strategies = linkedMapOf<String, StrategyMeta>()
        for (rule in rules) {
            val key = rule.strategy.qualifiedName!!.asString()
            strategies.computeIfAbsent(key) {
                StrategyMeta(rule.strategy, "strategy${strategies.size}")
            }
        }
        return strategies
    }

    private fun visit(type: KSType, path: List<String>, branch: MutableSet<String>, inferred: Boolean, rules: MaskingRuleSet) {
        val declaration = type.declaration as? KSClassDeclaration ?: return
        val name = declaration.qualifiedName!!.asString()
        if (!declaration.isTraversed() || name in branch || inferred && rules.isMatchedByName(name)) {
            visitByName(type, rules)
            return
        }

        branch.add(name)
        val isInferred = inferred || !declaration.isJsonOrMasked()
        val typeMask = declaration.findAnnotation(LoggingTypes.mask)
        for (field in parse(declaration)) {
            val fieldPath = path + field.jsonName
            if (field.mask != null) {
                rules.addPath(fieldPath, maskStrategy(field.mask, typeMask), isInferred)
                continue
            }
            val fieldType = if (type.arguments.isEmpty()) field.type else field.typeIn(type)
            visitFieldType(fieldType, fieldPath, branch, isInferred || fieldType != field.type, rules)
        }
        if (declaration.isSealed()) {
            for (permitted in declaration.getSealedSubclasses()) {
                visit(withTypeArgumentsOf(type, permitted, rules), path, branch, true, rules)
            }
        }
        branch.remove(name)
    }

    private fun visitFieldType(fieldType: KSType, path: List<String>, branch: MutableSet<String>, inferred: Boolean, rules: MaskingRuleSet) {
        val expanded = fieldType.expandAlias(resolver)
        val type = expanded.makeNotNullable()
        val isInferred = inferred || expanded !== fieldType
        val typeName = type.declaration.qualifiedName?.asString()
        val isElementWrapper = typeName in LoggingTypes.elementWrappers
        if (type.isCollection() || isElementWrapper) {
            val argument = type.arguments.firstOrNull()?.type?.resolve() ?: return
            visitFieldType(argument, path, branch, isInferred || isElementWrapper, rules)
            return
        }
        val isMutableMap = typeName == MUTABLE_MAP.canonicalName
        if (type.isMap() || isMutableMap) {
            val argument = type.arguments.getOrNull(1)?.type?.resolve() ?: return
            visitFieldType(argument, path + "*", branch, isInferred || isMutableMap, rules)
            return
        }
        visit(type, path, branch, isInferred, rules)
    }

    /**
     * Masks by name the fields of a type whose path is not known: it repeats at any depth or is wrapped into a type
     * with a custom writer. Every class is visited once, its type arguments are visited where they are written.
     */
    private fun visitByName(type: KSType, rules: MaskingRuleSet) {
        val expanded = type.expandAlias(resolver)
        for (argument in expanded.arguments) {
            argument.type?.resolve()?.let { visitByName(it, rules) }
        }
        val declaration = expanded.declaration as? KSClassDeclaration ?: return
        if (!rules.addTypeByName(declaration.qualifiedName!!.asString())) {
            return
        }
        if (!declaration.isTraversed()) {
            warnIfMasked(declaration)
            return
        }
        val typeMask = declaration.findAnnotation(LoggingTypes.mask)
        for (field in parse(declaration)) {
            if (field.mask != null) {
                rules.addName(field.jsonName, maskStrategy(field.mask, typeMask))
            } else {
                visitByName(field.type, rules)
            }
        }
        for (permitted in declaration.getSealedSubclasses()) {
            visitByName(permitted.asStarProjectedType(), rules)
        }
    }

    private fun warnIfMasked(declaration: KSClassDeclaration) {
        if (declaration.getDeclaredProperties().any { it.findMask(declaration) != null }) {
            kspLogger.warn("@Mask on fields of ${declaration.qualifiedName!!.asString()} is ignored: masking rules are generated only for types annotated with @Json or @Mask", declaration)
        }
    }

    private fun withTypeArgumentsOf(sealedType: KSType, permitted: KSClassDeclaration, rules: MaskingRuleSet): KSType {
        val supertype = permitted.superTypes.map { it.resolve().expandAlias(resolver) }.first { it.declaration == sealedType.declaration }
        val indexes = permitted.typeParameters.map { parameter -> supertype.arguments.indexOfFirst { it.type?.resolve()?.declaration == parameter } }
        if (indexes.any { it < 0 }) {
            sealedType.arguments.forEach { argument -> argument.type?.resolve()?.let { visitByName(it, rules) } }
        }
        val arguments = indexes.zip(permitted.asStarProjectedType().arguments) { index, star -> sealedType.arguments.getOrNull(index) ?: star }
        return permitted.asType(arguments)
    }

    private fun maskStrategy(mask: KSAnnotation, typeMask: KSAnnotation?): KSClassDeclaration {
        val strategy = mask.findValueNoDefault<KSType>("value") ?: typeMask?.findValue<KSType>("value") ?: return maskingFull()
        return strategy.declaration as KSClassDeclaration
    }

    private fun maskingFull(): KSClassDeclaration = resolver.getClassDeclarationByName(resolver.getKSNameFromString(LoggingTypes.maskingFull.canonicalName))!!

    private fun parse(type: KSClassDeclaration): List<MaskingField> {
        val nameConverter = type.getNameConverter()
        val fields = ArrayList<MaskingField>()
        if (type.isJavaRecord()) {
            for (constructor in type.getConstructors()) {
                constructor.parameters.forEachIndexed { index, component ->
                    val jsonName = jsonName(component.name!!.asString(), component.findAnnotation(LoggingTypes.jsonField), nameConverter)
                    fields.add(MaskingField(jsonName, component.type.resolve(), component.findAnnotation(LoggingTypes.mask)) { constructor.asMemberOf(it).parameterTypes[index]!! })
                }
            }
            return fields
        }
        for (property in type.getAllProperties()) {
            if (property.isAnnotationPresent(LoggingTypes.jsonSkip)) {
                continue
            }
            val jsonField = property.findAnnotation(LoggingTypes.jsonField) ?: property.constructorParameter(type)?.findAnnotation(LoggingTypes.jsonField)
            fields.add(MaskingField(jsonName(property.simpleName.asString(), jsonField, nameConverter), property.type.resolve(), property.findMask(type)) { property.asMemberOf(it) })
        }
        return fields
    }

    private fun jsonName(name: String, jsonField: KSAnnotation?, nameConverter: KspCommonUtils.NameConverter?): String {
        if (jsonField != null) {
            return jsonField.findValueNoDefault<String>("value")?.takeIf { it.isNotBlank() } ?: name
        }
        return nameConverter?.convert(name) ?: name
    }

    private fun KSPropertyDeclaration.constructorParameter(type: KSClassDeclaration): KSValueParameter? =
        type.primaryConstructor?.parameters?.firstOrNull { it.name?.asString() == this.simpleName.asString() }

    private fun KSPropertyDeclaration.findMask(type: KSClassDeclaration): KSAnnotation? =
        this.findAnnotation(LoggingTypes.mask)
            ?: this.constructorParameter(type)?.findAnnotation(LoggingTypes.mask)
            ?: this.getter?.findAnnotation(LoggingTypes.mask)
            ?: this.findOverridee()?.findMask(type)

    private fun KSClassDeclaration.isSealed(): Boolean = this.modifiers.contains(Modifier.SEALED)

    private fun KSClassDeclaration.isTraversed(): Boolean = this.isSealed() || this.isJsonOrMasked()

    private fun KSClassDeclaration.isJsonOrMasked(): Boolean {
        return this.isAnnotationPresent(LoggingTypes.json)
            || this.isAnnotationPresent(LoggingTypes.jsonWriter)
            || this.isAnnotationPresent(LoggingTypes.mask)
    }
}

private object LoggingTypes {
    val mask = ClassName("io.koraframework.logging.common.annotation", "Mask")
    val json = ClassName("io.koraframework.json.common.annotation", "Json")
    val jsonWriter = ClassName("io.koraframework.json.common.annotation", "JsonWriter")
    val jsonNullable = ClassName("io.koraframework.json.common", "JsonNullable")
    val jsonField = ClassName("io.koraframework.json.common.annotation", "JsonField")
    val jsonSkip = ClassName("io.koraframework.json.common.annotation", "JsonSkip")
    val maskingRules = ClassName("io.koraframework.logging.common.masking", "MaskingRules")
    val maskingFull = ClassName("io.koraframework.logging.common.masking", "MaskingFull")
    val elementWrappers = setOf(ARRAY, ITERABLE, MUTABLE_ITERABLE, MUTABLE_COLLECTION, MUTABLE_LIST, MUTABLE_SET, jsonNullable).map { it.canonicalName }.toSet()
}

private class MaskingField(val jsonName: String, val type: KSType, val mask: KSAnnotation?, val typeIn: (KSType) -> KSType)

private data class MaskingRule(val path: List<String>, val strategy: KSClassDeclaration)

/**
 * Collects the rules of a masked type, one strategy for a path and one for a field name.
 *
 * When a path or a name gets different strategies the value is masked completely. Rules matched by name go last.
 */
private class MaskingRuleSet(private val maskingFull: KSClassDeclaration) {
    private val paths = LinkedHashMap<List<String>, PathRule>()
    private val names = LinkedHashMap<String, KSClassDeclaration>()
    private val typesByName = HashSet<String>()

    /**
     * @param inferred whether the path leads through a subtype, a type argument, a typealias or a wrapper: a rule of the
     * logged type for the same field name also applies there and can only be made stricter
     */
    fun addPath(path: List<String>, strategy: KSClassDeclaration, inferred: Boolean) {
        val previous = paths[path]
        paths[path] = if (previous == null) PathRule(strategy, inferred) else PathRule(strictest(previous.strategy, strategy), previous.inferred && inferred)
    }

    fun addName(name: String, strategy: KSClassDeclaration) {
        names[name] = names[name]?.let { strictest(it, strategy) } ?: strategy
    }

    /**
     * @return whether the type is seen for the first time
     */
    fun addTypeByName(type: String): Boolean = typesByName.add(type)

    /**
     * @return whether a type behind an inferred path is matched by name: it already is, or there are too many paths
     */
    fun isMatchedByName(type: String): Boolean = paths.size >= MAX_INFERRED_PATHS || type in typesByName

    fun rules(): List<MaskingRule> {
        val byName = LinkedHashMap(names)
        val result = ArrayList<MaskingRule>()
        for ((path, rule) in paths) {
            val other = when {
                path.size == 1 -> byName.remove(path.first())
                rule.inferred -> paths[listOf(path.last())]?.strategy
                else -> null
            }
            result.add(MaskingRule(path, other?.let { strictest(rule.strategy, it) } ?: rule.strategy))
        }
        byName.mapTo(result) { (name, strategy) -> MaskingRule(listOf(name), strategy) }
        return result
    }

    private fun strictest(first: KSClassDeclaration, second: KSClassDeclaration): KSClassDeclaration =
        if (first.qualifiedName!!.asString() == second.qualifiedName!!.asString()) first else maskingFull

    private class PathRule(val strategy: KSClassDeclaration, val inferred: Boolean)

    private companion object {
        /** Keeps the generated method far below the 64 KB that the JVM allows. */
        const val MAX_INFERRED_PATHS = 1000
    }
}

private data class StrategyMeta(val type: KSClassDeclaration, val parameterName: String)
