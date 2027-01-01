package io.koraframework.database.symbol.processor.cassandra

import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import io.koraframework.database.symbol.processor.AbstractEntitySymbolProcessor
import io.koraframework.database.symbol.processor.model.DbEntity

class CassandraEntitySymbolProcessor(environment: SymbolProcessorEnvironment) : AbstractEntitySymbolProcessor(environment) {
    private val generator = CassandraEntityGenerator(environment.codeGenerator)

    override val entityAnnotation = CassandraTypes.entity
    override val invalidEntityMessage = "@EntityCassandra only works on records and java bean like classes"

    override fun generateMappers(entity: DbEntity) {
        generator.generateRowMapper(entity, false)
        generator.generateResultSetMapper(entity, false)
        generator.generateListResultSetMapper(entity, false)
    }
}
