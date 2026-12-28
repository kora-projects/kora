package io.koraframework.kora.app.ksp

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isPublic
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import io.koraframework.kora.app.ksp.exception.DependencySourceFormatter
import io.koraframework.ksp.common.FunctionUtils.isSuspend
import io.koraframework.ksp.common.exception.ProcessingErrorException


object KoraAppUtils {
    internal fun KSFunctionDeclaration.validateFactoryIsNotSuspend(type: KSType) {
        if (isSuspend()) {
            throw ProcessingErrorException(
                """
                Component factory method cannot be suspend:
                  type: ${DependencySourceFormatter.type(type)}
                """.trimIndent() + DependencySourceFormatter.locationSection(this) + "\n\n" + """
                Fix:
                  - Make it a regular function (use runBlocking inside if needed).
                """.trimIndent(),
                this
            )
        }
    }

    fun KSClassDeclaration.validateComponent(): Boolean {
        findSinglePublicConstructor()
        return true
    }

    fun KSClassDeclaration.findSinglePublicConstructor(): KSFunctionDeclaration {
        val primaryConstructor = primaryConstructor
        if (primaryConstructor != null && primaryConstructor.isPublic()) return primaryConstructor

        val constructors = getConstructors()
            .filter { c -> c.isPublic() }
            .toList()
        if (constructors.isEmpty()) {
            throw ProcessingErrorException(
                """
                @Component type has no public constructors:
                  class: ${qualifiedName?.asString()}

                Fix:
                  - Add one public constructor.
                  - Move construction to a module function if constructor cannot be public.
                """.trimIndent(), this
            )
        }
        if (constructors.size > 1) {
            throw ProcessingErrorException(
                """
                @Component type has more than one public constructor:
                  class: ${qualifiedName?.asString()}
                """.trimIndent() + "\n  found: " + DependencySourceFormatter.constructors(constructors) + "\n\n" + """
                Fix:
                  - Keep exactly one public constructor.
                  - Make extra constructors non-public.
                """.trimIndent(), this
            )
        }
        return constructors[0]
    }
}
