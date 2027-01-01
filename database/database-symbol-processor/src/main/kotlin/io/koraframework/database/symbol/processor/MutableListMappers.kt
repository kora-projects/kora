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

    /**
     * Builds a mapper of `MutableList<T>` on top of the mapper of `List<T>`, which the lambda can use as `_mapper`.
     */
    fun fromListMapper(resolver: Resolver, mapperType: KSType, lambda: String): () -> ExtensionResult {
        val mapperDeclaration = mapperType.declaration as KSClassDeclaration
        val mutableListType = mapperType.arguments[0].type!!.resolve()
        val listType = resolver.getClassDeclarationByName(LIST.canonicalName)!!.asType(mutableListType.arguments)
        val listMapperType = mapperDeclaration.asType(
            listOf(resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(listType), Variance.INVARIANT))
        )
        return {
            ExtensionResult.CodeBlockResult(
                mapperDeclaration,
                { listMapper -> CodeBlock.of("%L.let { _mapper -> %T { $lambda } }", listMapper, mapperType.toTypeName()) },
                mapperType,
                null,
                listOf(listMapperType),
                listOf(null)
            )
        }
    }
}
