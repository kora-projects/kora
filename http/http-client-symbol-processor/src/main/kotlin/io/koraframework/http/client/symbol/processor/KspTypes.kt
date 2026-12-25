package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeReference
import com.squareup.kotlinpoet.ClassName
import io.koraframework.ksp.common.KspCommonUtils.resolveToUnderlying

// typealiases are expanded so that alias-typed parameters are handled like their underlying types
internal fun KSTypeReference.resolveUnaliased(): KSType {
    val underlying = resolveToUnderlying()
    return if (resolve().isMarkedNullable) underlying.makeNullable() else underlying
}

internal fun KSType.isClass(className: ClassName) = declaration.qualifiedName?.asString() == className.canonicalName
