package io.koraframework.database.symbol.processor.cassandra

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.Modifier
import io.koraframework.database.symbol.processor.cassandra.type.CassandraTypes
import io.koraframework.database.symbol.processor.entity.DbEntity
import io.koraframework.ksp.common.BaseSymbolProcessor

class CassandraEntitySymbolProcessor(environment: SymbolProcessorEnvironment) : BaseSymbolProcessor(environment) {
    private val generator = CassandraEntityGenerator(environment.codeGenerator)

    override fun processRound(resolver: Resolver): List<KSAnnotated> {
        for (annotated in resolver.getSymbolsWithAnnotation(CassandraTypes.entity.canonicalName)) {
            if (annotated !is KSClassDeclaration || !annotated.modifiers.contains(Modifier.DATA)) {
                kspLogger.error("@EntityCassandra only works on records and java bean like classes", annotated)
                continue
            }
            val entity = DbEntity.parseEntity(annotated.asStarProjectedType())
            if (entity == null) {
                kspLogger.error("Can't parse entity from type: $annotated", annotated)
                continue
            }
            generator.generateRowMapper(entity, false)
            generator.generateResultSetMapper(entity, false)
            generator.generateListResultSetMapper(entity, false)
        }
        return emptyList()
    }
}
