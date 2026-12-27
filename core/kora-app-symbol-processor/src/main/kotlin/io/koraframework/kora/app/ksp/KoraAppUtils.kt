package io.koraframework.kora.app.ksp

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isPublic
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeArgument
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Variance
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

    /**
     * Expands typealiases, including the ones used as type arguments, into the types they stand for,
     * keeping the use-site type arguments and nullability.
     */
    internal fun KSType.expandAlias(resolver: Resolver): KSType {
        val alias = this.declaration
        if (alias is KSTypeAlias) {
            val substitution = alias.typeParameters.map { it.name.asString() }.zip(this.arguments).toMap()
            val expanded = alias.type.resolve().substituteTypeParameters(substitution, resolver).expandAlias(resolver)
            return if (this.isMarkedNullable) expanded.makeNullable() else expanded
        }
        if (!this.containsAlias()) {
            return this
        }
        return this.replace(this.arguments.map { argument ->
            val type = argument.type?.resolve() ?: return@map argument
            resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(type.expandAlias(resolver)), argument.variance)
        })
    }

    private fun KSType.containsAlias(): Boolean = this.declaration is KSTypeAlias || this.arguments.any { it.type?.resolve()?.containsAlias() == true }

    private fun KSType.substituteTypeParameters(substitution: Map<String, KSTypeArgument>, resolver: Resolver): KSType {
        if (substitution.isEmpty()) {
            return this
        }
        val declaration = this.declaration
        if (declaration is KSTypeParameter) {
            val argumentType = substitution[declaration.name.asString()]?.type?.resolve() ?: return this
            return if (this.isMarkedNullable) argumentType.makeNullable() else argumentType
        }
        return this.replace(this.arguments.map { argument ->
            val type = argument.type?.resolve() ?: return@map argument
            val typeDeclaration = type.declaration
            val useSiteArgument = if (typeDeclaration is KSTypeParameter) substitution[typeDeclaration.name.asString()] else null
            if (useSiteArgument != null && useSiteArgument.type == null) {
                return@map useSiteArgument
            }
            val variance = if (argument.variance == Variance.INVARIANT && useSiteArgument != null) useSiteArgument.variance else argument.variance
            resolver.getTypeArgument(resolver.createKSTypeReferenceFromKSType(type.substituteTypeParameters(substitution, resolver)), variance)
        })
    }
}
