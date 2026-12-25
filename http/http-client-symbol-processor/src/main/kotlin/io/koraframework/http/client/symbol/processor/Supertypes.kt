package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeArgument
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Variance
import com.squareup.kotlinpoet.ClassName

private data class KSParameter(val typeParam: KSTypeParameter, val typeArg: KSTypeArgument)

internal fun KSType.findSupertype(resolver: Resolver, targetClass: ClassName): KSType? {
    return this.findSupertype(resolver, targetClass, getTypeParams(this))
}

private fun KSType.findSupertype(
    resolver: Resolver,
    targetClass: ClassName,
    superTypes: List<KSParameter>,
): KSType? {
    val decl = this.declaration
    if (decl !is KSClassDeclaration) {
        return null
    }

    for (superType in decl.superTypes) {
        val supertypeResolved = superType.resolve()
        val supertypeDecl = supertypeResolved.declaration
        if (supertypeDecl is KSClassDeclaration && supertypeDecl.qualifiedName?.asString() == targetClass.canonicalName) {
            val enriched = enrich(resolver, supertypeResolved, superTypes)
            return enriched
        }

        val currentTypes = getTypeParams(supertypeResolved)
        val resultedTypes = combineParams(superTypes, currentTypes)

        val recursiveAttempt = supertypeResolved.findSupertype(resolver, targetClass, resultedTypes)
        if (recursiveAttempt != null) {
            return recursiveAttempt
        }
    }
    return null
}

private fun getTypeParams(type: KSType): MutableList<KSParameter> {
    val typeParams = mutableListOf<KSParameter>()
    if (type.declaration.typeParameters.isNotEmpty()) {
        for ((index, parameter) in type.declaration.typeParameters.withIndex()) {
            val typeArg = type.arguments[index]
            typeParams.add(KSParameter(parameter, typeArg))
        }
    }
    return typeParams
}

private fun combineParams(
    superTypes: List<KSParameter>,
    currentTypes: List<KSParameter>
): MutableList<KSParameter> {
    val result = mutableListOf<KSParameter>()
    for (currentType in currentTypes) {
        val initSize = result.size
        for (superType in superTypes) {
            if (superType.typeParam.qualifiedName?.asString() == currentType.typeArg.type?.resolve()?.declaration?.qualifiedName?.asString()) {
                result.add(KSParameter(currentType.typeParam, superType.typeArg))
                break
            }
        }
        if (result.size == initSize) {
            result.add(currentType)
        }
    }

    return result
}

private fun enrich(
    resolver: Resolver,
    type: KSType,
    superParams: List<KSParameter>
): KSType {
    if (type.arguments.isNotEmpty()) {
        val argsForReplace = mutableListOf<KSTypeArgument>()
        val argsReplaced = mutableListOf<KSTypeArgument>()
        for (currentArg in type.arguments) {
            if (currentArg.type == null) {
                continue
            }

            val curSize = argsReplaced.size

            val curArgTypeRef = currentArg.type!!
            val curArgType = curArgTypeRef.resolve()
            val curArgDec = curArgType.declaration
            if (curArgDec is KSClassDeclaration) {
                val enrichedCurArgType = enrich(resolver, curArgType, superParams)
                if (enrichedCurArgType != curArgType) {
                    val enrichedTypeRef = resolver.createKSTypeReferenceFromKSType(enrichedCurArgType)
                    val enrichedTypeArg = resolver.getTypeArgument(enrichedTypeRef, Variance.INVARIANT)
                    argsForReplace.add(enrichedTypeArg)
                    argsReplaced.add(enrichedTypeArg)
                }
            } else if (curArgDec is KSTypeParameter) {
                for (superParam in superParams) {
                    if (superParam.typeParam.qualifiedName?.asString() == curArgDec.qualifiedName?.asString()) {
                        argsForReplace.add(superParam.typeArg)
                        argsReplaced.add(superParam.typeArg)
                        break
                    }
                }
            }

            if (argsReplaced.size == curSize) {
                argsForReplace.add(currentArg)
            }
        }

        if (argsReplaced.isNotEmpty()) {
            return type.replace(argsForReplace)
        }
    }

    return type
}
