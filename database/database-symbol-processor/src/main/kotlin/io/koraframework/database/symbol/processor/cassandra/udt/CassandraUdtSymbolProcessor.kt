package io.koraframework.database.symbol.processor.cassandra.udt

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSAnnotated
import io.koraframework.database.symbol.processor.cassandra.CassandraTypes.udt
import io.koraframework.ksp.common.BaseSymbolProcessor
import io.koraframework.ksp.common.visitClass

class CassandraUdtSymbolProcessor(val environment: SymbolProcessorEnvironment) : BaseSymbolProcessor(environment) {
    override fun processRound(resolver: Resolver): List<KSAnnotated> {
        val resultExtractorGenerator = UserDefinedTypeResultExtractorGenerator(environment, resolver)
        val statementSetterGenerator = UserDefinedTypeStatementSetterGenerator(environment, resolver)
        val symbols = resolver.getSymbolsWithAnnotation(udt.canonicalName)
        val unprocessed = mutableListOf<KSAnnotated>()
        for (udtType in symbols) {
            if (!udtType.validateAll()) {
                unprocessed.add(udtType)
                continue
            }
            udtType.visitClass {
                resultExtractorGenerator.generate(it)
                statementSetterGenerator.generate(it)
            }
        }
        return unprocessed
    }

}
