package ru.tinkoff.kora.kora.app.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import ru.tinkoff.kora.kora.app.ksp.extension.ExtensionFactory
import ru.tinkoff.kora.kora.app.ksp.extension.Extensions

class ProcessingContext(
    var resolver: Resolver,
    val kspLogger: KSPLogger,
    val codeGenerator: CodeGenerator,
    extensionFactories: List<ExtensionFactory>
) {
    val serviceTypesHelper = ServiceTypesHelper(resolver)
    val extensions = Extensions.create(extensionFactories, resolver, kspLogger, codeGenerator)
    val dependencyHintProvider = DependencyModuleHintProvider(resolver)
}
