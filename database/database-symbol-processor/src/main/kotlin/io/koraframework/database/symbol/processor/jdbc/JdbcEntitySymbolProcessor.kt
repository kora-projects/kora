package io.koraframework.database.symbol.processor.jdbc

import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import io.koraframework.database.symbol.processor.AbstractEntitySymbolProcessor
import io.koraframework.database.symbol.processor.model.DbEntity

class JdbcEntitySymbolProcessor(environment: SymbolProcessorEnvironment) : AbstractEntitySymbolProcessor(environment) {
    private val generator = JdbcEntityGenerator(environment.codeGenerator)

    override val entityAnnotation = JdbcTypes.jdbcEntity
    override val invalidEntityMessage = "@EntityJdbc only works on data classes, records and java bean like classes"

    override fun generateMappers(entity: DbEntity) {
        generator.generateRowMapper(entity, false)
        generator.generateListResultSetMapper(entity, false)
        generator.generateResultSetMapper(entity, false)
    }
}
