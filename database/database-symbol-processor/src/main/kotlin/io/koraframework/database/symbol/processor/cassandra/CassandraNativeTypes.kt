package io.koraframework.database.symbol.processor.cassandra

import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.asTypeName
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.time.*
import kotlin.reflect.KClass

object CassandraNativeTypes {
    private val nativeTypes = listOf(
        accessorType(Boolean::class, "Boolean"),
        accessorType(Short::class, "Short"),
        accessorType(Int::class, "Int"),
        accessorType(Long::class, "Long"),
        accessorType(Double::class, "Double"),
        accessorType(String::class, "String"),
        accessorType(BigDecimal::class, "BigDecimal"),
        accessorType(ByteBuffer::class, "ByteBuffer"),
        accessorType(LocalDate::class, "LocalDate"),
        CassandraNativeType.of(
            LocalDateTime::class.asTypeName(),
            { rsName, i -> CodeBlock.of("%N.get(%L, %T::class.java)", rsName, i, LocalDateTime::class) },
            { stmt, variableName, idx -> CodeBlock.of("%N.set(%L, %L, %T::class.java)", stmt, idx, variableName, LocalDateTime::class) },
        ),
        accessorType(Instant::class, "Instant"),
        accessorType(LocalTime::class, "LocalTime"),
        CassandraNativeType.of(
            ZonedDateTime::class.asTypeName(),
            { rsName, i -> CodeBlock.of("%N.get(%L, %T::class.java)", rsName, i) },
            { stmt, variableName, idx -> CodeBlock.of("%N.setLocalTime(%L, %L, %T::class.java)", stmt, idx, variableName, ZonedDateTime::class) },
        ),
    ).flatMap { listOf(it, CassandraNativeType.of(it.type().copy(true), it::extract, it::bind)) }

    private fun accessorType(type: KClass<*>, accessor: String) = CassandraNativeType.of(
        type.asTypeName(),
        { rsName, i -> CodeBlock.of("%N.get$accessor(%L)", rsName, i) },
        { stmt, variableName, idx -> CodeBlock.of("%N.set$accessor(%L, %L)", stmt, idx, variableName) },
    )

    fun findNativeType(typeName: TypeName): CassandraNativeType? {
        for (nativeParameterType in nativeTypes) {
            if (nativeParameterType.type() == typeName) {
                return nativeParameterType
            }
        }
        return null
    }
}
