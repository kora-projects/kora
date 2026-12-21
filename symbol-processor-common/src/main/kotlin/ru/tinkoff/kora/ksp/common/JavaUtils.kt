package ru.tinkoff.kora.ksp.common

import com.google.devtools.ksp.isConstructor
import com.google.devtools.ksp.symbol.*

object JavaUtils {
    fun KSClassDeclaration.isRecord(): Boolean {
        if (origin != Origin.JAVA && origin != Origin.JAVA_LIB) {
            return false
        }
        if (classKind != ClassKind.CLASS) {
            return false
        }
        return superTypes.any { it.resolve().declaration.qualifiedName?.asString() == "java.lang.Record" }
    }

    fun KSClassDeclaration.recordComponents(): Sequence<KSFunctionDeclaration> {
        require(isRecord())
        val accessors = this.recordAccessors()
        val canonicalConstructor = this.canonicalRecordConstructor(accessors) ?: return emptySequence()
        return canonicalConstructor.parameters.asSequence().mapNotNull { accessors[it.name?.asString()] }
    }

    fun KSClassDeclaration.recordComponentParameter(accessor: KSFunctionDeclaration): KSValueParameter? {
        require(isRecord())
        return this.canonicalRecordConstructor(this.recordAccessors())
            ?.parameters
            ?.firstOrNull { it.name?.asString() == accessor.simpleName.asString() }
    }

    private fun KSClassDeclaration.recordAccessors(): Map<String, KSFunctionDeclaration> = this.getAllFunctions()
        .filter { it.parameters.isEmpty() }
        .filter { !it.isConstructor() }
        .filter { !it.modifiers.contains(Modifier.PRIVATE) && !it.modifiers.contains(Modifier.JAVA_STATIC) }
        .associateBy { it.simpleName.asString() }

    private fun KSClassDeclaration.canonicalRecordConstructor(accessors: Map<String, KSFunctionDeclaration>): KSFunctionDeclaration? = this.getAllFunctions()
        .filter { it.isConstructor() }
        .filter { constructor ->
            constructor.parameters.all { parameter ->
                val accessorType = accessors[parameter.name?.asString()]?.returnType?.resolve()?.makeNotNullable()
                accessorType != null && accessorType == parameter.type.resolve().makeNotNullable()
            }
        }
        .maxByOrNull { it.parameters.size }
}
