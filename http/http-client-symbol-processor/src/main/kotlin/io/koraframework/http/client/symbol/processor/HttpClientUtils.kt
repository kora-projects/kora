package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.symbol.KSClassDeclaration
import io.koraframework.ksp.common.getOuterClassesAsPrefix

internal const val DEPENDENCIES_HOLDER_PREFIX = "Dependencies"

fun KSClassDeclaration.clientName() = getOuterClassesAsPrefix() + simpleName.getShortName() + "_ClientImpl"

fun KSClassDeclaration.configName() = getOuterClassesAsPrefix() + simpleName.getShortName() + "_Config"

fun KSClassDeclaration.moduleName() = getOuterClassesAsPrefix() + simpleName.getShortName() + "_Module"

internal fun mapKeyError(annotation: String, keyType: String): String {
    return """
        $annotation map parameter has unsupported key type:
          $keyType

        Problem:
          HTTP query, header, and cookie maps use map keys as HTTP names, so keys must be String.

        Hint:
          The map value type may be converted, but the key is used directly as the query/header/cookie name.

        Fix:
          Change the parameter type to Map<String, T>, or use separate annotated parameters for non-string keys.
    """.trimIndent()
}
