package io.koraframework.s3.client.kora.symbol.processor

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.ksp.common.BaseSymbolProcessor
import io.koraframework.s3.client.kora.symbol.processor.common.S3ClassNames
import io.koraframework.s3.client.kora.symbol.processor.gen.BucketsConfigGenerator
import io.koraframework.s3.client.kora.symbol.processor.gen.ClientGenerator
import io.koraframework.s3.client.kora.symbol.processor.gen.ModuleGenerator
import java.io.IOException


class S3ClientSymbolProcessor(val env: SymbolProcessorEnvironment) : BaseSymbolProcessor(env) {
    override fun processRound(resolver: Resolver): List<KSAnnotated> {
        val toDefer = mutableListOf<KSAnnotated>()
        for (symbol in resolver.getSymbolsWithAnnotation(S3ClassNames.Annotation.client.canonicalName)) {
            if (symbol.validateAll()) {
                process(resolver, symbol)
            } else {
                toDefer.add(symbol)
            }
        }
        return toDefer
    }

    private fun process(resolver: Resolver, symbol: KSAnnotated) {
        val s3client = symbol as KSClassDeclaration
        val packageName = s3client.packageName.asString()

        try {
            val bucketsConfig = BucketsConfigGenerator.generate(s3client)
            if (bucketsConfig != null) {
                val configFile = FileSpec.get(packageName, bucketsConfig)
                configFile.writeTo(env.codeGenerator, false)
            }
            val module = ModuleGenerator.generate(s3client)
            val moduleFile = FileSpec.get(packageName, module)
            moduleFile.writeTo(codeGenerator = env.codeGenerator, aggregating = false)

            val client = ClientGenerator.generate(resolver, s3client)
            val implFile = FileSpec.get(packageName, client)
            implFile.writeTo(env.codeGenerator, false)
        } catch (e: IOException) {
            throw IllegalStateException(
                """
                Kora internal error: failed to write generated S3 client files for '${s3client.qualifiedName?.asString()}'.

                This is not caused by the S3 client declaration itself. Check that KSP can write to the generated sources directory and that no generated file is locked by another process.
                """.trimIndent(),
                e
            )
        }

    }
}
