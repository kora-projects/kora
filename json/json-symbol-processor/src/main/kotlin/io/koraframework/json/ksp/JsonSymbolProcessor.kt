package io.koraframework.json.ksp

import com.google.devtools.ksp.isConstructor
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyGetter
import com.google.devtools.ksp.symbol.Modifier
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.BaseSymbolProcessor
import io.koraframework.ksp.common.LogUtils
import io.koraframework.ksp.common.exception.ProcessingErrorException
import org.slf4j.LoggerFactory
import org.slf4j.event.Level

class JsonSymbolProcessor(
    environment: SymbolProcessorEnvironment
) : BaseSymbolProcessor(environment) {
    private val log = LoggerFactory.getLogger(JsonSymbolProcessor::class.java)
    private val processedReaders = HashSet<String>()
    private val processedWriters = HashSet<String>()
    private val codeGenerator: CodeGenerator = environment.codeGenerator
    private fun getSupportedAnnotationTypes() = setOf(
        JsonTypes.json.canonicalName,
        JsonTypes.jsonReaderAnnotation.canonicalName,
        JsonTypes.jsonWriterAnnotation.canonicalName,
    )

    override fun processRound(resolver: Resolver): List<KSAnnotated> {
        val knownType = KnownType(resolver)
        val jsonProcessor = JsonProcessor(
            resolver,
            kspLogger,
            codeGenerator,
            knownType
        )
        val symbolsToProcess = getSupportedAnnotationTypes().map { resolver.getSymbolsWithAnnotation(it).toList() }.flatten().distinct()
        if (log.isDebugEnabled) {
            LogUtils.logElementsFull(log, Level.DEBUG, "Generating Json Readers & Writers for", symbolsToProcess.filter { it.isAnnotationPresent(JsonTypes.json) })
            LogUtils.logElementsFull(log, Level.DEBUG, "Generating JsonWriters for", symbolsToProcess.filter { it.isAnnotationPresent(JsonTypes.jsonWriterAnnotation) })
            LogUtils.logElementsFull(log, Level.DEBUG, "Generating JsonReaders for", symbolsToProcess.filter { it.isAnnotationPresent(JsonTypes.jsonReaderAnnotation) })
        }
        val symbolsToDelay = arrayListOf<KSAnnotated>()
        for (it in symbolsToProcess) {
            if (!it.validateAll()) {
                symbolsToDelay.add(it)
                continue
            }
            try {
                when (it) {
                    is KSClassDeclaration -> {
                        if (it.isAnnotationPresent(JsonTypes.json) || (it.isAnnotationPresent(JsonTypes.jsonReaderAnnotation) && it.isAnnotationPresent(JsonTypes.jsonWriterAnnotation))) {
                            if (processedReaders.add(it.qualifiedName!!.asString())) {
                                jsonProcessor.generateReader(it)
                            }
                            if (processedWriters.add(it.qualifiedName!!.asString())) {
                                jsonProcessor.generateWriter(it)
                            }
                        } else if (it.isAnnotationPresent(JsonTypes.jsonReaderAnnotation)) {
                            if (processedReaders.add(it.qualifiedName!!.asString())) {
                                jsonProcessor.generateReader(it)
                            }
                        } else if (it.isAnnotationPresent(JsonTypes.jsonWriterAnnotation)) {
                            if (processedWriters.add(it.qualifiedName!!.asString())) {
                                jsonProcessor.generateWriter(it)
                            }
                        }
                    }

                    is KSFunctionDeclaration -> {
                        if (it.isConstructor() && it.isAnnotationPresent(JsonTypes.jsonReaderAnnotation)) {
                            val clazz = it.parentDeclaration!! as KSClassDeclaration
                            if (processedReaders.add(clazz.qualifiedName!!.asString())) {
                                jsonProcessor.generateReader(clazz)
                            }
                        } else if (it.isAnnotationPresent(JsonTypes.jsonReaderAnnotation)) {
                            val enclosing = enclosingType(it)
                            if (enclosing == null) {
                                kspLogger.error(
                                    "@JsonReader on a method is supported only for a static factory method of a class or enum (in Kotlin: declared in the companion object)",
                                    it
                                )
                            } else if (processedReaders.add(enclosing.qualifiedName!!.asString())) {
                                jsonProcessor.generateReader(enclosing)
                            }
                        }
                        if (it.isAnnotationPresent(JsonTypes.jsonWriterAnnotation)) {
                            val enclosing = enclosingType(it)
                            if (enclosing == null) {
                                kspLogger.error(
                                    "@JsonWriter on a method is supported only for a method of a class",
                                    it
                                )
                            } else if (processedWriters.add(enclosing.qualifiedName!!.asString())) {
                                jsonProcessor.generateWriter(enclosing)
                            }
                        }
                    }

                    is KSPropertyGetter -> {
                        val enclosing = enclosingType(it.receiver)
                        if (enclosing != null && enclosing.modifiers.contains(Modifier.ENUM) && it.isAnnotationPresent(JsonTypes.jsonWriterAnnotation)) {
                            if (processedWriters.add(enclosing.qualifiedName!!.asString())) {
                                jsonProcessor.generateWriter(enclosing)
                            }
                        }
                    }
                }
            } catch (e: ProcessingErrorException) {
                e.printError(kspLogger)
            }
        }
        return symbolsToDelay
    }

    private fun enclosingType(member: KSDeclaration): KSClassDeclaration? {
        val parent = member.parentDeclaration as? KSClassDeclaration ?: return null
        return if (parent.isCompanionObject) parent.parentDeclaration as? KSClassDeclaration else parent
    }
}

class JsonSymbolProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): JsonSymbolProcessor {
        return JsonSymbolProcessor(environment)
    }
}
