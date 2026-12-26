package io.koraframework.ksp.common

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isOpen
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterSpec.Companion.builder
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.ksp.common.TagUtils.addTag

class FieldFactory(builder: TypeSpec.Builder, constructor: FunSpec.Builder, prefix: String) {
    private val builder: TypeSpec.Builder
    private val constructor: FunSpec.Builder
    private val fields: MutableMap<FieldKey, String> = HashMap()
    private val prefix: String

    operator fun get(mapperType: TypeName, resultMapperTag: String?): String? {
        return fields[FieldKey(mapperType, resultMapperTag)]
    }

    operator fun get(mapperType: ClassName, mappedType: KSType, element: KSAnnotated): String {
        val type = mapperType.parameterizedBy(mappedType.toTypeName().copy(false))
        val tags = TagUtils.parseTagValue(element)
        val key = FieldKey(type, tags)
        return fields[key]!!
    }

    operator fun get(mapperClass: KSType, resultMapperTag: String?): String {
        val mapperType: TypeName = mapperClass.toTypeName()
        return fields[FieldKey(mapperType, resultMapperTag)]!!
    }

    internal data class FieldKey(val typeName: TypeName, val tag: String?)

    init {
        this.builder = builder
        this.constructor = constructor
        this.prefix = prefix
    }

    fun add(typeName: TypeName, tag: String?): String = addField(typeName, tag) { name ->
        addConstructorParameter(name, typeName, tag)
    }

    fun add(typeName: TypeName, initializer: CodeBlock): String = addField(typeName, null) { name ->
        constructor.addStatement("this.%N = %L", name, initializer)
    }

    fun add(typeMirror: KSType, tag: String?): String = addMapper(typeMirror.toTypeName(), typeMirror, tag, parameterTag = null)

    fun add(mapping: MappingData?, fieldParserType: TypeName): String {
        val typeName = mapping?.mapper?.toTypeName() ?: fieldParserType
        return addMapper(typeName, mapping?.mapper, mapping?.tag, parameterTag = mapping?.tag)
    }

    private fun addMapper(typeName: TypeName, mapper: KSType?, tag: String?, parameterTag: String?): String = addField(typeName, tag) { name ->
        val decl = mapper?.declaration
        if (tag == null && decl is KSClassDeclaration && !decl.isOpen() && decl.getConstructors().count() == 1 && decl.getConstructors().first().parameters.isEmpty()) {
            constructor.addStatement("this.%N = %T()", name, typeName)
        } else {
            addConstructorParameter(name, typeName, parameterTag)
        }
    }

    private fun addField(typeName: TypeName, tag: String?, initialize: (String) -> Unit): String {
        val key = FieldKey(typeName, tag)
        val existed = fields[key]
        if (existed != null) {
            return existed
        }
        val name = prefix + (fields.size + 1)
        fields[key] = name
        builder.addProperty(name, typeName, KModifier.PRIVATE)
        initialize(name)
        return name
    }

    private fun addConstructorParameter(name: String, typeName: TypeName, tag: String?) {
        constructor.addParameter(builder(name, typeName).addTag(tag).build())
        constructor.addStatement("this.%N = %N", name, name)
    }
}
