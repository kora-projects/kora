package io.koraframework.kora.app.ksp.exception

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSValueParameter
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.kora.app.ksp.common.DependencySourceFormatter
import io.koraframework.kora.app.ksp.declaration.ComponentDeclaration

object ComponentDeclarationFormatter {

    fun candidate(resolver: Resolver, candidate: ComponentDeclaration): String {
        return "\n  - ${candidate.type.toTypeName()}${DependencySourceFormatter.tagSuffix(resolver, candidate.tag)} from ${candidate.declarationString()}"
    }

    /**
     * "Required at" section for a dependency claim of the component: its signature and the requested parameter.
     * Starts with blank line so it can be appended right after the previous section.
     */
    fun requiredAtSection(declaration: ComponentDeclaration, claimSource: KSAnnotated?): String {
        var msg = "\n\nRequired at:\n  " + requiredAt(declaration, claimSource)
        if (claimSource is KSValueParameter) {
            msg += "\n  parameter: " + DependencySourceFormatter.parameter(claimSource)
        }
        return msg
    }

    private fun requiredAt(declaration: ComponentDeclaration, claimSource: KSAnnotated?): String {
        val function = findFunction(claimSource) ?: findFunction(declaration.source)
        if (function == null || function.parentDeclaration !is KSClassDeclaration) {
            return declaration.declarationString()
        }
        return DependencySourceFormatter.signature(function, claimSource)
    }

    private fun findFunction(element: KSNode?): KSFunctionDeclaration? {
        var e = element
        while (e != null) {
            if (e is KSFunctionDeclaration) {
                return e
            }
            if (e is KSClassDeclaration) {
                return null
            }
            e = e.parent
        }
        return null
    }
}
