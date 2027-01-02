package io.koraframework.http.server.symbol.procesor

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.Origin
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.BaseSymbolProcessor
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.exception.ProcessingErrorException
import io.koraframework.ksp.common.visitClass

class HttpControllerProcessor(
    environment: SymbolProcessorEnvironment
) : BaseSymbolProcessor(environment) {
    private val codeGenerator: CodeGenerator = environment.codeGenerator

    override fun processRound(resolver: Resolver): List<KSAnnotated> {
        val routeProcessor = RouteProcessor(resolver)
        val symbols = resolver.getSymbolsWithAnnotation(HttpServerClassNames.httpController.canonicalName)
        val unableToProcess = symbols.filterNot { it.validateAll() }.toList()
        for (symbol in symbols.filter { it.validateAll() }) {
            symbol.visitClass { declaration ->
                try {
                    processController(declaration, routeProcessor)
                } catch (e: ProcessingErrorException) {
                    e.printError(kspLogger)
                } catch (e: Exception) {
                    throw IllegalStateException("Kora internal error: failed to generate HTTP server controller module for ${declaration.qualifiedName?.asString()}", e)
                }
            }
        }
        return unableToProcess
    }

    private fun processController(declaration: KSClassDeclaration, routeProcessor: RouteProcessor) {
        val packageName = declaration.packageName.asString()
        val moduleName = declaration.toClassName().simpleNames.joinToString("_") + "Module"
        val moduleBuilder = TypeSpec.interfaceBuilder(moduleName)
            .generated(HttpControllerProcessor::class)
            .addAnnotation(CommonClassNames.module)
            .addOriginatingKSFile(declaration)

        val fileSpec = FileSpec.builder(
            packageName = packageName,
            fileName = moduleName
        )

        val prefix = declaration.findAnnotation(HttpServerClassNames.httpController)!!
            .arguments
            .firstOrNull { it.name?.asString() == "value" && it.origin != Origin.SYNTHETIC }
            ?.value as String?
        if (prefix == "") {
            throw ProcessingErrorException("""
                Explicit empty controller prefix is not allowed.

                Fix:
                  Use @HttpController without an argument for routes with no common prefix, or specify the desired path prefix, for example @HttpController("/api").
                """.trimIndent(), declaration)
        }
        val rootPath = prefix?.trim() ?: ""
        val routes = declaration.getAllFunctions().filter { it.findHttpRoute() != null }
        val generatedNames = HashSet<String>()
        routes.forEach { function ->
            val funBuilder = routeProcessor.buildHttpRouteFunction(declaration, rootPath, function, generatedNames)
            moduleBuilder.addFunction(funBuilder.build())
        }
        fileSpec.addType(moduleBuilder.build()).build().writeTo(codeGenerator = codeGenerator, aggregating = false)
    }
}
