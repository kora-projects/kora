package io.koraframework.logging.symbol.processor

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isPublic
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Origin
import com.google.devtools.ksp.symbol.Variance
import com.squareup.kotlinpoet.ARRAY
import com.squareup.kotlinpoet.ITERABLE
import com.squareup.kotlinpoet.MUTABLE_COLLECTION
import com.squareup.kotlinpoet.MUTABLE_ITERABLE
import com.squareup.kotlinpoet.MUTABLE_LIST
import com.squareup.kotlinpoet.MUTABLE_MAP
import com.squareup.kotlinpoet.MUTABLE_SET
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.CommonClassNames.isCollection
import io.koraframework.ksp.common.CommonClassNames.isMap
import io.koraframework.ksp.common.KspCommonUtils
import io.koraframework.ksp.common.KspCommonUtils.expandAlias
import io.koraframework.ksp.common.KspCommonUtils.getNameConverter
import io.koraframework.ksp.common.isJavaRecord

/**
 * Collects rules for the `@Mask` fields that the rules of [MaskingRulesGenerator] do not match, because the field is
 * behind a sealed type, a type argument, a typealias, a wrapper or a recursive type, takes `@Mask` from a getter or a
 * parent type, or is written under another name.
 *
 * A field gets a rule for its path. A field of a type that repeats at any depth or is wrapped into a type with a custom
 * writer gets a rule for its name, and so does every field once the rules have grown to [MAX_SIZE].
 *
 * @param matchedTypes types that `matchedRules` are collected from, with their paths
 */
internal class UnmatchedMaskCollector(
    private val resolver: Resolver,
    private val root: KSClassDeclaration,
    private val matchedTypes: Set<VisitedType>,
    matchedRules: List<MaskingRuleMeta>
) {
    private val matchedPaths = matchedRules.map { it.path.joinToString(".").split(".") }.toSet()

    private val writtenTypes = LinkedHashMap<String, WrittenType>()
    private val maskedTypes = HashSet<String>()
    private val recursiveTypes = HashMap<String, Boolean>()
    private val typesByName = HashSet<String>()
    private val visited = HashSet<Pair<KSType, List<String>>>()
    private val unmatched = LinkedHashMap<Pair<List<String>, String>, MaskingRuleMeta>()
    private var size = matchedRules.size

    fun collect(): List<MaskingRuleMeta> {
        findWrittenTypes()
        findMaskedTypes()
        visit(root.asStarProjectedType(), emptyList())
        return unmatched.values.toList()
    }

    private fun findWrittenTypes() {
        val queue = ArrayDeque(classesOf(root.asStarProjectedType()).entries)
        while (queue.isNotEmpty()) {
            val (name, declaration) = queue.removeFirst()
            if (name !in writtenTypes) {
                val writtenType = parse(declaration)
                writtenTypes[name] = writtenType
                queue.addAll(writtenType.references.entries)
            }
        }
    }

    private fun findMaskedTypes() {
        val types = writtenTypes.entries.reversed()
        var size = -1
        while (size != maskedTypes.size) {
            size = maskedTypes.size
            for ((name, type) in types) {
                if (type.masks.isNotEmpty() || type.references.keys.any { it in maskedTypes }) {
                    maskedTypes.add(name)
                }
            }
        }
    }

    private fun visit(fieldType: KSType, path: List<String>) {
        val type = fieldType.expandAlias(resolver).makeNotNullable()
        if (classesOf(type).keys.none { it in maskedTypes }) {
            return
        }
        val typeName = type.declaration.qualifiedName?.asString()
        if (type.isMap() || typeName == MUTABLE_MAP.canonicalName) {
            type.arguments.getOrNull(1)?.type?.let { visit(it.resolve(), path + "*") }
        } else if (type.isCollection() || typeName in elementWrappers) {
            type.arguments.firstOrNull()?.type?.let { visit(it.resolve(), path) }
        } else {
            visitFields(type, path)
        }
    }

    private fun visitFields(type: KSType, path: List<String>) {
        if (!visited.add(type to path)) {
            return
        }
        val name = type.declaration.qualifiedName!!.asString()
        if (VisitedType(name, path) !in matchedTypes) {
            size += path.size
            if (size > MAX_SIZE || isRecursive(name)) {
                visitByName(type)
                return
            }
        }

        val writtenType = writtenTypes.getValue(name)
        for (mask in writtenType.masks) {
            addUnmatched(path + mask.name, mask.strategy)
        }
        val owner = withoutStarProjections(type)
        for (field in writtenType.fields) {
            visit(if (type.arguments.isEmpty()) field.type else field.typeIn(owner), path + field.name)
        }
        for (subtype in writtenType.subtypes) {
            visitFields(withTypeArgumentsOf(type, subtype), path)
        }
        if (!writtenType.isTraversed) {
            type.arguments.forEach { argument -> argument.type?.let { visitByName(it.resolve()) } }
        }
    }

    /**
     * KSP fails to resolve members of a type with `*` in place of a parameter bounded by itself, such as `T : Comparable<T>`
     */
    private fun withoutStarProjections(type: KSType): KSType {
        val any = resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(resolver.builtIns.anyType.makeNullable()), Variance.INVARIANT)
        return type.replace(type.arguments.map { if (it.variance == Variance.STAR) any else it })
    }

    private fun visitByName(type: KSType) {
        val queue = ArrayDeque(classesOf(type).keys)
        while (queue.isNotEmpty()) {
            val name = queue.removeFirst()
            if (name in maskedTypes && typesByName.add(name)) {
                val writtenType = writtenTypes.getValue(name)
                writtenType.masks.forEach { addUnmatched(listOf(it.name), it.strategy) }
                queue.addAll(writtenType.references.keys)
            }
        }
    }

    private fun addUnmatched(path: List<String>, strategy: KSClassDeclaration) {
        if (path !in matchedPaths && listOf(path.last()) !in matchedPaths) {
            size += path.size
            unmatched[path to strategy.qualifiedName!!.asString()] = MaskingRuleMeta(path, strategy, true)
        }
    }

    private fun isRecursive(type: String): Boolean = recursiveTypes.getOrPut(type) {
        val reached = HashSet<String>()
        val queue = ArrayDeque(writtenTypes.getValue(type).references.keys)
        while (queue.isNotEmpty()) {
            val name = queue.removeFirst()
            if (reached.add(name)) {
                queue.addAll(writtenTypes.getValue(name).references.keys)
            }
        }
        type in reached
    }

    private fun withTypeArgumentsOf(sealedType: KSType, subtype: KSClassDeclaration): KSType {
        val sealedName = sealedType.declaration.qualifiedName!!.asString()
        val supertype = subtype.superTypes.map { it.resolve().expandAlias(resolver) }.first { it.declaration.qualifiedName?.asString() == sealedName }
        val indexes = subtype.typeParameters.map { parameter -> supertype.arguments.indexOfFirst { it.type?.resolve()?.declaration == parameter } }
        if (indexes.any { it < 0 }) {
            sealedType.arguments.forEach { argument -> argument.type?.let { visitByName(it.resolve()) } }
        }
        val arguments = indexes.zip(subtype.asStarProjectedType().arguments) { index, star -> sealedType.arguments.getOrNull(index) ?: star }
        return subtype.asType(arguments)
    }

    private fun parse(type: KSClassDeclaration): WrittenType {
        val packageName = type.packageName.asString()
        if (packageName.startsWith("java.") || packageName == "kotlin" || packageName.startsWith("kotlin.")) {
            return WrittenType(false, emptyList(), emptyList(), emptyList(), emptyMap())
        }
        val isSealed = type.modifiers.contains(Modifier.SEALED)
        val isTraversed = isSealed || type.isJsonOrMasked()
        val typeMask = type.findAnnotation(LoggingTypes.mask)
        val accessorMasks = accessorMasks(type, isTraversed)
        val masks = ArrayList<MaskedField>()
        val fields = ArrayList<WrittenField>()
        val references = LinkedHashMap<String, KSClassDeclaration>()
        for (field in writtenFields(type)) {
            val mask = field.mask ?: accessorMasks[field.propertyName]
            if (mask != null) {
                masks.add(MaskedField(field.name, strategy(mask, typeMask)))
            } else if (isTraversed) {
                fields.add(field)
                references.putAll(classesOf(field.type))
            }
        }
        val subtypes = if (isSealed) type.getSealedSubclasses().toList() else emptyList()
        subtypes.forEach { references[it.qualifiedName!!.asString()] = it }
        return WrittenType(isTraversed, masks, fields, subtypes, references)
    }

    private fun writtenFields(type: KSClassDeclaration): List<WrittenField> {
        val nameConverter = type.getNameConverter()
        if (type.isJavaRecord()) {
            return type.getConstructors().flatMap { constructor ->
                constructor.parameters.mapIndexed { index, component ->
                    val name = component.name!!.asString()
                    val jsonName = writtenName(name, component.findAnnotation(LoggingTypes.jsonField), nameConverter)
                    WrittenField(name, jsonName, component.findAnnotation(LoggingTypes.mask), component.type.resolve()) { constructor.asMemberOf(it).parameterTypes[index]!! }
                }
            }.toList()
        }
        return type.getAllProperties().filter { !it.isAnnotationPresent(LoggingTypes.jsonSkip) }.map { property ->
            val name = property.simpleName.asString()
            val parameter = type.primaryConstructor?.parameters?.firstOrNull { it.name?.asString() == name }
            val jsonField = property.findAnnotation(LoggingTypes.jsonField) ?: parameter?.findAnnotation(LoggingTypes.jsonField)
            val mask = property.findAnnotation(LoggingTypes.mask) ?: parameter?.findAnnotation(LoggingTypes.mask)
            WrittenField(name, writtenName(name, jsonField, nameConverter), mask, property.type.resolve()) { property.asMemberOf(it) }
        }.toList()
    }

    private fun writtenName(name: String, jsonField: KSAnnotation?, nameConverter: KspCommonUtils.NameConverter?): String {
        if (jsonField != null) {
            return jsonField.findValueNoDefault<String>("value")?.takeIf { it.isNotBlank() } ?: name
        }
        return nameConverter?.convert(name) ?: name
    }

    /**
     * @return `@Mask` of the getters by property name, those of the type itself take precedence over inherited ones
     */
    private fun accessorMasks(type: KSClassDeclaration, withInherited: Boolean): Map<String, KSAnnotation> {
        val masks = HashMap<String, KSAnnotation>()
        val supertypes = if (withInherited) type.getAllSuperTypes().map { it.declaration } else emptySequence()
        val declarations = sequenceOf<KSDeclaration>(type) + supertypes
        for (accessor in declarations.filterIsInstance<KSClassDeclaration>().flatMap { it.declarations }) {
            val name = accessor.simpleName.asString()
            if (accessor is KSPropertyDeclaration) {
                findMask(accessor, accessor.getter)?.let { masks.putIfAbsent(name, it) }
            } else if (accessor is KSFunctionDeclaration && accessor.parameters.isEmpty()) {
                findMask(accessor)?.let { mask ->
                    masks.putIfAbsent(name, mask)
                    if (name.startsWith("get")) {
                        masks.putIfAbsent(name.removePrefix("get").replaceFirstChar { it.lowercase() }, mask)
                    }
                }
            }
        }
        return masks
    }

    private fun findMask(vararg elements: KSAnnotated?): KSAnnotation? = elements.firstNotNullOfOrNull { it?.findAnnotation(LoggingTypes.mask) }

    /**
     * @return the strategy of the annotation, or [LoggingTypes.maskingFull] when the generated module can not take it as a
     * parameter
     */
    private fun strategy(mask: KSAnnotation, typeMask: KSAnnotation?): KSClassDeclaration {
        val written = mask.arguments.firstOrNull { it.origin != Origin.SYNTHETIC }?.value as KSType?
        val strategy = (written ?: typeMask?.findValue<KSType>("value"))?.declaration as KSClassDeclaration?
        val isUsable = strategy != null && strategy.typeParameters.isEmpty() && generateSequence<KSDeclaration>(strategy) { it.parentDeclaration }.all { it.isPublic() }
        return if (isUsable) strategy else resolver.getClassDeclarationByName(resolver.getKSNameFromString(LoggingTypes.maskingFull.canonicalName))!!
    }

    private fun classesOf(type: KSType): Map<String, KSClassDeclaration> {
        val classes = LinkedHashMap<String, KSClassDeclaration>()
        fun add(type: KSType) {
            val declaration = type.declaration as? KSClassDeclaration ?: return
            declaration.qualifiedName?.let { classes[it.asString()] = declaration }
            type.arguments.forEach { argument -> argument.type?.let { add(it.resolve()) } }
        }
        add(type.expandAlias(resolver))
        return classes
    }

    /**
     * @property isTraversed whether the fields without `@Mask` are followed
     * @property references classes mentioned in the types of [fields], and [subtypes]
     */
    private class WrittenType(
        val isTraversed: Boolean,
        val masks: List<MaskedField>,
        val fields: List<WrittenField>,
        val subtypes: List<KSClassDeclaration>,
        val references: Map<String, KSClassDeclaration>
    )

    private class WrittenField(val propertyName: String, val name: String, val mask: KSAnnotation?, val type: KSType, val typeIn: (KSType) -> KSType)

    private class MaskedField(val name: String, val strategy: KSClassDeclaration)

    private companion object {
        /** Rules and names in their paths, keeps the generated method below the 64 KB that the JVM allows. */
        const val MAX_SIZE = 3000
        val elementWrappers = setOf(ARRAY, ITERABLE, MUTABLE_ITERABLE, MUTABLE_COLLECTION, MUTABLE_LIST, MUTABLE_SET, LoggingTypes.jsonNullable).map { it.canonicalName }.toSet()
    }
}
