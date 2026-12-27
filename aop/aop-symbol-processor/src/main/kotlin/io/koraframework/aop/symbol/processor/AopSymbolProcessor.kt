package io.koraframework.aop.symbol.processor

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.isAbstract
import com.google.devtools.ksp.isOpen
import com.google.devtools.ksp.processing.*
import com.google.devtools.ksp.symbol.*
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.BaseSymbolProcessor
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.Either
import io.koraframework.ksp.common.KoraSymbolProcessingEnv
import io.koraframework.ksp.common.LogUtils
import io.koraframework.ksp.common.exception.ProcessingError
import io.koraframework.ksp.common.exception.ProcessingErrorException
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import java.util.*

class AopSymbolProcessor(
    environment: SymbolProcessorEnvironment,
) : BaseSymbolProcessor(environment) {
    private val log = LoggerFactory.getLogger(AopSymbolProcessor::class.java)
    private val codeGenerator: CodeGenerator = environment.codeGenerator
    private var aspectsLogged = false
    // Only stable identifiers cross rounds. KSP invalidates resolved symbols between rounds.
    private val pendingAbstractAspects = linkedMapOf<Triple<String, String?, Int?>, MutableMap<String, ProcessingError>>()

    override fun processRound(resolver: Resolver): List<KSAnnotated> {
        val aspectsFactories = ServiceLoader.load(KoraAspectFactory::class.java, KoraAspectFactory::class.java.classLoader)
        val aspects = aspectsFactories
            .mapNotNull { it.create(resolver) }
        if (!aspectsLogged && log.isDebugEnabled) {
            aspectsLogged = true
            log.debug("Discovered aspects:\n{}", aspects.joinToString("\n") { it.javaClass.canonicalName }.prependIndent("    "))
        }
        val aopProcessor = AopProcessor(aspects, resolver)
        val annotations = aspects.asSequence()
            .map { it.getSupportedAnnotationTypes() }
            .flatten()
            .mapNotNull { resolver.getClassDeclarationByName(it) }
            .toList()

        annotations
            .filter { !it.isAnnotationPresent(CommonClassNames.aopAnnotation) }
            .forEach { KoraSymbolProcessingEnv.logger.warn("Annotation ${it.simpleName.asString()} has no @AopAnnotation marker, it will not be handled by some util methods") }

        val deferred = mutableListOf<KSAnnotated>()
        val errors = mutableListOf<ProcessingError>()
        val symbolsToProcess = mutableMapOf<String, KSClassDeclaration>()

        for (annotation in annotations) {
            val annotationName = annotation.qualifiedName!!.asString()
            val symbols = resolver.getSymbolsWithAnnotation(annotationName)
            for (symbol in symbols) {
                when (val classDeclaration = symbol.findKsClassDeclaration()) {
                    is Either.Left -> classDeclaration.value.let {
                        when {
                            it == null -> {}
                            it.isAbstract() -> {
                                if (!rememberAbstractAspect(resolver, it, symbol, annotationName)) {
                                    deferred.add(symbol)
                                }
                            }
                            it.validateAll() -> symbolsToProcess[it.qualifiedName!!.asString()] = it
                            else -> deferred.add(symbol)
                        }
                    }

                    is Either.Right -> errors.add(classDeclaration.value)
                }
            }
        }

        errors.forEach { error ->
            error.print(this.kspLogger)
        }

        LogUtils.logElementsFull(log, Level.INFO, "Components with aspects found", symbolsToProcess.values)

        for (declarationEntry in symbolsToProcess) {
            KoraSymbolProcessingEnv.logger.info("Processing type ${declarationEntry.key} with aspects", declarationEntry.value)
            val typeSpec: TypeSpec
            try {
                typeSpec = aopProcessor.applyAspects(declarationEntry.value)
            } catch (e: ProcessingErrorException) {
                e.printError(this.kspLogger)
                continue
            }
            val containingFile = declarationEntry.value.containingFile!!
            val packageName = containingFile.packageName.asString()
            val fileSpec = FileSpec.builder(
                packageName = packageName,
                fileName = typeSpec.name!!
            )
            try {
                fileSpec.addType(typeSpec).build().writeTo(codeGenerator, false)
                val generated = declarationEntry.value
                if (generated.isAnnotationPresent(CommonClassNames.generated)) {
                    checkPropagatedAspects(resolver, generated)
                }
            } catch (_: FileAlreadyExistsException) {
            } catch (e: Throwable) {
                throw IllegalStateException(
                    """
                    Kora internal error: failed to write generated AOP proxy '${typeSpec.name}' for '${declarationEntry.key}'.

                    This is not caused by the annotated class itself. Check that KSP can write to the generated sources directory and that no generated file is locked by another process.
                    """.trimIndent(),
                    e
                )
            }
        }

        return deferred
    }

    private fun rememberAbstractAspect(
        resolver: Resolver,
        owner: KSClassDeclaration,
        source: KSAnnotated,
        annotationName: String,
    ): Boolean {
        val function = when (source) {
            is KSFunctionDeclaration -> source
            is KSValueParameter -> source.parent as? KSFunctionDeclaration
            else -> null
        }
        val signature = if (function == null) null else functionSignature(resolver, function) ?: return false
        val parameterIndex = if (source is KSValueParameter) function?.parameters?.indexOf(source) else null
        val application = Triple(owner.qualifiedName!!.asString(), signature, parameterIndex)
        pendingAbstractAspects.getOrPut(application) { linkedMapOf() }
            .putIfAbsent(annotationName, ProcessingError(abstractClassError(owner), source))
        return true
    }

    @OptIn(KspExperimental::class)
    private fun functionSignature(resolver: Resolver, function: KSFunctionDeclaration): String? =
        resolver.mapToJvmSignature(function)?.let { function.simpleName.asString() + it }

    override fun finishProcessing() {
        pendingAbstractAspects.values.forEach { it.values.first().print(kspLogger) }
    }

    private fun checkPropagatedAspects(resolver: Resolver, generated: KSClassDeclaration) {
        pendingAbstractAspects.entries.removeIf { (application, aspects) ->
            val (ownerName, signature, parameterIndex) = application
            val owner = resolver.getClassDeclarationByName(ownerName) ?: return@removeIf false
            if (!owner.asStarProjectedType().isAssignableFrom(generated.asStarProjectedType())) {
                return@removeIf false
            }
            val target = if (signature == null) {
                generated
            } else {
                val function = owner.declarations.filterIsInstance<KSFunctionDeclaration>()
                    .firstOrNull { functionSignature(resolver, it) == signature } ?: return@removeIf false
                val overriding = generated.declarations.filterIsInstance<KSFunctionDeclaration>()
                    .firstOrNull { resolver.overrides(it, function) } ?: return@removeIf false
                if (parameterIndex == null) overriding else overriding.parameters.getOrNull(parameterIndex)
            }
            target?.annotations?.forEach {
                aspects.remove(it.annotationType.resolve().declaration.qualifiedName?.asString())
            }
            aspects.isEmpty()
        }
    }

    private fun KSAnnotated.findKsClassDeclaration(): Either<KSClassDeclaration?, ProcessingError> = when (this) {
        is KSValueParameter -> when (val declarationParent = this.parent) {
            is KSFunctionDeclaration -> declarationParent.findKsClassDeclaration()
            is KSClassDeclaration -> declarationParent.findKsClassDeclaration()
            else -> Either.left(null)
        }

        is KSClassDeclaration -> when {
            classKind == ClassKind.CLASS && isAbstract() -> Either.left(this)
            classKind == ClassKind.CLASS && !isOpen() -> Either.right(ProcessingError(closedClassError(this), this))
            classKind == ClassKind.CLASS && findAopConstructor() == null -> Either.right(ProcessingError(missingConstructorError(this), this))
            classKind == ClassKind.CLASS -> Either.left(this)
            else -> Either.left(null)
        }

        is KSFunctionDeclaration -> when {
            !isOpen() -> Either.right(ProcessingError(closedFunctionError(this), this))
            parentDeclaration is KSClassDeclaration -> (parentDeclaration as KSClassDeclaration).findKsClassDeclaration()
            else -> Either.right(ProcessingError(topLevelFunctionError(this), this))
        }

        else -> Either.left(null)
    }

    private fun abstractClassError(declaration: KSClassDeclaration): String {
        return """
            AOP aspect cannot be applied to abstract class '${declaration.qualifiedName?.asString()}'.

            AOP requires a concrete class to proxy. No generated implementation carries this annotation for the indicated target.

            Fix:
              - Move the aspect annotation to a concrete open class.
              - For a member aspect, move the annotation to the corresponding open override in a concrete class.
        """.trimIndent()
    }

    private fun closedClassError(declaration: KSClassDeclaration): String {
        return """
            AOP aspect cannot be applied to class '${declaration.qualifiedName?.asString()}' because the class is not open.

            Fix: mark the class as open, or move the aspect annotation to an open member function.
            Example: open class ${declaration.simpleName.asString()}
        """.trimIndent()
    }

    private fun missingConstructorError(declaration: KSClassDeclaration): String {
        return """
            AOP proxy cannot be generated for '${declaration.qualifiedName?.asString()}': no suitable constructor was found.

            Fix: provide at least one public or protected constructor that can be called from the generated proxy.
        """.trimIndent()
    }

    private fun closedFunctionError(function: KSFunctionDeclaration): String {
        return """
            AOP aspect cannot be applied to function '${function.parentDeclaration}#${function.simpleName.asString()}' because the function is not open.

            Fix: mark the function as open, or apply the aspect to an open class.
            Example: open fun ${function.simpleName.asString()}(...)
        """.trimIndent()
    }

    private fun topLevelFunctionError(function: KSFunctionDeclaration): String {
        return """
            AOP aspect cannot be applied to top-level function '${function.simpleName.asString()}'.

            Fix: move the function into an open class and apply the aspect to an open member function.
        """.trimIndent()
    }
}


class AopSymbolProcessorProvider : SymbolProcessorProvider {

    override fun create(
        environment: SymbolProcessorEnvironment
    ): SymbolProcessor {
        return AopSymbolProcessor(environment)
    }
}
