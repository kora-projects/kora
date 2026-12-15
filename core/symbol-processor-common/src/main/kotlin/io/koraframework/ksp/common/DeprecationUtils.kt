package io.koraframework.ksp.common

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.symbol.*
import com.squareup.kotlinpoet.AnnotationSpec

object DeprecationUtils {
    private val deprecatedAnnotations = setOf("kotlin.Deprecated", "java.lang.Deprecated")

    val suppressDeprecation = AnnotationSpec.builder(Suppress::class).addMember("%S", "DEPRECATION").build()

    fun KSClassDeclaration.usesDeprecated(): Boolean {
        val visited = HashSet<KSTypeParameter>()
        return this.declarationUsesDeprecated(visited)
            || this.superTypes.any { it.resolve().usesDeprecated(visited) }
            || this.getConstructors().any { it.declarationUsesDeprecated(visited) }
            || this.getAllFunctions().any { it.declarationUsesDeprecated(visited) }
            || this.getAllProperties().any { it.declarationUsesDeprecated(visited) }
    }

    private fun KSDeclaration.isDeprecated(): Boolean {
        var declaration: KSDeclaration? = this
        while (declaration != null) {
            if (declaration.annotations.any { it.isDeprecatedAnnotation() }) {
                return true
            }
            declaration = declaration.parentDeclaration
        }
        return false
    }

    private fun KSAnnotation.isDeprecatedAnnotation() = this.shortName.asString() == "Deprecated"
        && this.annotationType.resolve().declaration.qualifiedName?.asString() in deprecatedAnnotations

    private fun KSDeclaration.declarationUsesDeprecated(visited: MutableSet<KSTypeParameter>): Boolean {
        if (this.isDeprecated() || this.annotationsUseDeprecated(visited)) {
            return true
        }
        return when (this) {
            is KSFunctionDeclaration -> this.returnType?.resolve()?.usesDeprecated(visited) == true
                || this.extensionReceiver?.resolve()?.usesDeprecated(visited) == true
                || this.parameters.any { it.annotationsUseDeprecated(visited) || it.type.resolve().usesDeprecated(visited) }

            is KSPropertyDeclaration -> this.type.resolve().usesDeprecated(visited)
                || this.extensionReceiver?.resolve()?.usesDeprecated(visited) == true

            else -> false
        }
    }

    private fun KSAnnotated.annotationsUseDeprecated(visited: MutableSet<KSTypeParameter>) = this.annotations.any { it.usesDeprecated(visited) }

    private fun KSAnnotation.usesDeprecated(visited: MutableSet<KSTypeParameter>): Boolean = this.annotationType.resolve().usesDeprecated(visited)
        || this.arguments.any { annotationValueUsesDeprecated(it.value, visited) }

    private fun annotationValueUsesDeprecated(value: Any?, visited: MutableSet<KSTypeParameter>): Boolean = when (value) {
        is KSType -> value.usesDeprecated(visited)
        is KSAnnotation -> value.usesDeprecated(visited)
        is List<*> -> value.any { annotationValueUsesDeprecated(it, visited) }
        else -> false
    }

    private fun KSType.usesDeprecated(visited: MutableSet<KSTypeParameter>): Boolean {
        if (this.isError) {
            return false
        }
        return when (val declaration = this.declaration) {
            is KSTypeParameter -> visited.add(declaration) && declaration.bounds.any { it.resolve().usesDeprecated(visited) }
            is KSTypeAlias -> declaration.isDeprecated() || declaration.type.resolve().usesDeprecated(visited)
                || this.arguments.any { it.type?.resolve()?.usesDeprecated(visited) == true }

            else -> declaration.isDeprecated() || this.arguments.any { it.type?.resolve()?.usesDeprecated(visited) == true }
        }
    }
}
