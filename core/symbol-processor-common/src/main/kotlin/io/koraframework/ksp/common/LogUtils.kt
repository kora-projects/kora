package io.koraframework.ksp.common

import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSName
import org.slf4j.Logger
import org.slf4j.event.Level

object LogUtils {

    fun logElementsFull(logger: Logger, level: Level, prefix: String, elements: Collection<KSAnnotated>) {
        logElements(logger, level, prefix, elements, "\n") { it.qualifiedName }
    }

    fun logElementsSimple(logger: Logger, level: Level, prefix: String, elements: Collection<KSAnnotated>) {
        logElements(logger, level, prefix, elements, ", ") { it.simpleName }
    }

    private fun logElements(logger: Logger, level: Level, prefix: String, elements: Collection<KSAnnotated>, separator: String, name: (KSDeclaration) -> KSName?) {
        if (elements.isNotEmpty() && logger.isEnabledForLevel(level)) {
            val out = elements.joinToString(separator) { (it as? KSDeclaration)?.let(name)?.asString() ?: it.toString() }
                .prependIndent("    ")

            logger.makeLoggingEventBuilder(level).log("$prefix:\n{}", out)
        }
    }
}
