package io.koraframework.database.symbol.processor

import com.squareup.kotlinpoet.ANY
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.MUTABLE_COLLECTION
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.joinToCode
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.database.symbol.processor.model.DbEntity
import io.koraframework.ksp.common.exception.ProcessingErrorException

class EmbeddedCollectionAggregator(private val databaseName: String, private val resultSetMapper: ClassName) {

    fun aggregateRows(entity: DbEntity, loopStart: String, readFields: CodeBlock, loopEnd: String): CodeBlock {
        val collections = entity.embeddedCollections
        if (collections.size > 1) {
            throw ProcessingErrorException(embeddedCollectionCountError(entity, collections.size), collections[1].property)
        }
        val rootIdColumns = entity.rootIdColumns
        if (rootIdColumns.isEmpty()) {
            throw ProcessingErrorException(missingRootIdError(entity), entity.rootErrorElement)
        }
        val collection = collections[0]
        val collectionName = collection.parent.property.simpleName.asString()
        val entityTypeName = entity.type.toTypeName().copy(false)
        val singleId = rootIdColumns.singleOrNull()
        val keyTypeName = singleId?.type?.toTypeName()?.copy(true) ?: List::class.asClassName().parameterizedBy(ANY.copy(true))
        return CodeBlock.builder()
            .addStatement("val _roots = ArrayList<%T>()", LambdaTypeName.get(returnType = entityTypeName))
            .addStatement("val _children = HashMap<%T, %T<%T>>()", keyTypeName, MUTABLE_COLLECTION, collection.elementType.toTypeName().copy(false))
            .add(loopStart).indent().add("\n")
            .add(readFields)
            .add(
                if (singleId != null) CodeBlock.of("val _key = %N\n", singleId.variableName)
                else CodeBlock.of("val _key = listOf<Any?>(%L)\n", rootIdColumns.map { CodeBlock.of("%N", it.variableName) }.joinToCode(", "))
            )
            .add("val _existing = _children[_key]\n")
            .add("if (_existing == null) {").indent().add("\n")
            .add("_children[_key] = %N\n", collectionName)
            .add("_roots.add { %L }\n", entity.buildInstance())
            .unindent().add("} else {").indent().add("\n")
            .add("_existing.addAll(%N)\n", collectionName)
            .unindent().add("}\n")
            .unindent().add(loopEnd).add("\n")
            .addStatement("val _result = _roots.map { it() }")
            .build()
    }

    private fun embeddedCollectionCountError(entity: DbEntity, collectionCount: Int): String {
        return """
            Invalid $databaseName one-to-many entity mapper for `${entity.classDeclaration.qualifiedName?.asString()}`.

            `${resultSetMapper.simpleName}<List<${entity.classDeclaration.simpleName.asString()}>>` supports exactly one `@Embedded` collection field, but found $collectionCount.
            Multiple collection joins cannot be safely aggregated into a single result shape.

            Fix: keep one `@Embedded` collection in this entity, split the query into separate repository methods, or map the result manually with a custom mapper.
        """.trimIndent()
    }

    private fun missingRootIdError(entity: DbEntity): String {
        return """
            Invalid $databaseName one-to-many entity mapper for `${entity.classDeclaration.qualifiedName?.asString()}`.

            The root entity must have an `@Id` column outside the embedded collection.
            Root fields: ${entity.rootFieldsDescription}

            Fix: add `@Id` to one of the root fields, or to a field inside an embedded root object.
            Do not put the only `@Id` on the `@Embedded` collection element.
        """.trimIndent()
    }
}
