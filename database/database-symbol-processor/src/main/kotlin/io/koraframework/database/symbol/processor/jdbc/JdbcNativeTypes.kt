package io.koraframework.database.symbol.processor.jdbc

import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.asTypeName
import java.math.BigDecimal
import java.sql.Types
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.reflect.KClass

object JdbcNativeTypes {
    private val types = listOf(
        accessorType(Boolean::class, "Boolean", "BOOLEAN"),
        accessorType(Short::class, "Short", "SMALLINT"),
        accessorType(Int::class, "Int", "INTEGER"),
        accessorType(Long::class, "Long", "BIGINT"),
        accessorType(Double::class, "Double", "DOUBLE"),
        accessorType(String::class, "String", "VARCHAR"),
        objectType(BigDecimal::class, "NUMERIC"),
        accessorType(ByteArray::class, "Bytes", "VARBINARY"),
        objectType(LocalDateTime::class, "TIMESTAMP"),
        objectType(LocalDate::class, "DATE"),
    ).flatMap { listOf(it, JdbcNativeType.of(it.type().copy(true), it::extract, it::bind, it::bindNull)) }

    private fun accessorType(type: KClass<*>, accessor: String, sqlType: String) = JdbcNativeType.of(
        type.asTypeName(),
        { rsName, i -> CodeBlock.of("%N.get$accessor(%L)", rsName, i) },
        { stmt, variableName, idx -> CodeBlock.of("%N.set$accessor(%L, %L)", stmt, idx, variableName) },
        bindNull(sqlType)
    )

    private fun objectType(type: KClass<*>, sqlType: String) = JdbcNativeType.of(
        type.asTypeName(),
        { rsName, i -> CodeBlock.of("%N.getObject(%L, %T::class.java)", rsName, i, type) },
        { stmt, variableName, idx -> CodeBlock.of("%N.setObject(%L, %L, %T.$sqlType)", stmt, idx, variableName, Types::class) },
        bindNull(sqlType)
    )

    private fun bindNull(sqlType: String): (String, Int) -> CodeBlock = { stmt, idx -> CodeBlock.of("%N.setNull(%L, %T.$sqlType)", stmt, idx, Types::class) }

    fun findNativeType(typeName: TypeName) = types.firstOrNull { it.type() == typeName }
}
