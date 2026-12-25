package io.koraframework.database.symbol.processor.jdbc.extension

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import io.koraframework.database.symbol.processor.common.DbUtils
import io.koraframework.database.symbol.processor.jdbc.type.JdbcTypes
import io.koraframework.kora.app.ksp.extension.ExtensionResult
import io.koraframework.kora.app.ksp.extension.KoraExtension
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.CommonClassNames.isList

// JdbcRowMapper<T>
// JdbcResultSetMapper<T>
// JdbcResultSetMapper<List<T>>
class JdbcTypesExtension() : KoraExtension {
    override fun getDependencyGenerator(resolver: Resolver, type: KSType, tag: String?): (() -> ExtensionResult)? {
        if (tag != null) return null
        if (type.declaration.qualifiedName == null) {
            return null
        }
        if (type.declaration.qualifiedName!!.asString() == JdbcTypes.jdbcRowMapper.canonicalName) {
            val rowType = type.arguments[0].type!!.resolve()
            if (rowType.isMarkedNullable) {
                return null
            }
            if (rowType.declaration.isAnnotationPresent(JdbcTypes.jdbcEntity)) {
                return generatedByProcessor(resolver, rowType.declaration as KSClassDeclaration, JdbcTypes.jdbcRowMapper)
            }
            return null
        }
        if (type.declaration.qualifiedName!!.asString() == JdbcTypes.jdbcResultSetMapper.canonicalName) {
            val resultType = type.arguments[0].type!!.resolve()
            if (resultType.isMarkedNullable) {
                return null
            }
            if (resultType.isList()) {
                val rowType = resultType.arguments[0].type!!.resolve()
                if (rowType.isMarkedNullable) {
                    return null
                }
                if (rowType.declaration.isAnnotationPresent(JdbcTypes.jdbcEntity)) {
                    return generatedByProcessor(resolver, rowType.declaration as KSClassDeclaration, "ListJdbcResultSetMapper")
                }

                return DbUtils.rowMapperBasedResultSetMapper(resolver, JdbcTypes.jdbcResultSetMapper, JdbcTypes.jdbcRowMapper, "listResultSetMapper", resultType, rowType)
            } else {
                if (resultType.declaration.isAnnotationPresent(JdbcTypes.jdbcEntity)) {
                    return generatedByProcessor(resolver, resultType.declaration as KSClassDeclaration, JdbcTypes.jdbcResultSetMapper)
                }
                return DbUtils.rowMapperBasedResultSetMapper(resolver, JdbcTypes.jdbcResultSetMapper, JdbcTypes.jdbcRowMapper, "singleResultSetMapper", resultType, resultType)
            }
        }
        return null
    }
}
