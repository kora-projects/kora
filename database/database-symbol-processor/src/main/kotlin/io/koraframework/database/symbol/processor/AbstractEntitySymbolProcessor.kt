package io.koraframework.database.symbol.processor

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.squareup.kotlinpoet.ClassName
import io.koraframework.database.symbol.processor.model.DbEntity
import io.koraframework.ksp.common.BaseSymbolProcessor

abstract class AbstractEntitySymbolProcessor(environment: SymbolProcessorEnvironment) : BaseSymbolProcessor(environment) {
    protected abstract val entityAnnotation: ClassName
    protected abstract val invalidEntityMessage: String

    protected abstract fun generateMappers(entity: DbEntity)

    override fun processRound(resolver: Resolver): List<KSAnnotated> {
        for (annotated in resolver.getSymbolsWithAnnotation(entityAnnotation.canonicalName)) {
            if (annotated !is KSClassDeclaration || !annotated.modifiers.contains(Modifier.DATA)) {
                kspLogger.error(invalidEntityMessage, annotated)
                continue
            }
            val entity = DbEntity.parseEntity(annotated.asStarProjectedType())
            if (entity == null) {
                kspLogger.error("Can't parse entity from type: $annotated", annotated)
                continue
            }
            generateMappers(entity)
        }
        return emptyList()
    }
}
