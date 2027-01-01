package io.koraframework.database.symbol.processor

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Variance
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.MUTABLE_LIST
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.kora.app.ksp.extension.ExtensionResult

internal object MutableListMappers {

    fun KSType.isMutableList() = declaration.qualifiedName?.asString() == MUTABLE_LIST.canonicalName

    fun fromListMapper(resolver: Resolver, mapperType: KSType, lambda: String): () -> ExtensionResult {
        val mapperDeclaration = mapperType.declaration as KSClassDeclaration
        fun mapperOf(type: KSType) = mapperDeclaration.asType(
            listOf(resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(type), Variance.INVARIANT))
        )
        val mutableListType = mapperType.arguments[0].type!!.resolve()
        val mutableListMapperType = mapperOf(mutableListType)
        val listMapperType = mapperOf(resolver.getClassDeclarationByName(LIST.canonicalName)!!.asType(mutableListType.arguments))
        return {
            ExtensionResult.CodeBlockResult(
                mapperDeclaration,
                { listMapper -> CodeBlock.of("%L.let { _mapper: %T -> %T { $lambda } }", listMapper, listMapperType.toTypeName(), mutableListMapperType.toTypeName()) },
                mutableListMapperType,
                null,
                listOf(listMapperType),
                listOf(null)
            )
        }
    }
}
