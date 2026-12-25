package io.koraframework.resilient.symbol.processor.aop

import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import io.koraframework.aop.symbol.processor.KoraAspect
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.FunctionUtils.isCompletionStage
import io.koraframework.ksp.common.FunctionUtils.isFlux
import io.koraframework.ksp.common.FunctionUtils.isFuture
import io.koraframework.ksp.common.FunctionUtils.isMono
import io.koraframework.ksp.common.FunctionUtils.isVoid
import io.koraframework.ksp.common.exception.ProcessingErrorException
import java.util.concurrent.CompletionStage
import java.util.concurrent.Future

internal fun checkReturnTypeSupported(function: KSFunctionDeclaration, annotationType: ClassName) {
    val unsupportedType: Any = when {
        function.isFuture() -> Future::class.java
        function.isCompletionStage() -> CompletionStage::class.java
        function.isMono() -> CommonClassNames.mono
        function.isFlux() -> CommonClassNames.flux
        else -> return
    }
    throw ProcessingErrorException(unsupportedReturnTypeError("@${annotationType.simpleName}", function, unsupportedType), function)
}

internal fun Resolver.resolveContract(function: KSFunctionDeclaration, annotationType: ClassName, baseContract: ClassName): KSType {
    checkReturnTypeSupported(function, annotationType)

    val contract = function.findAnnotation(annotationType)!!.findValue<KSType>("value")!!
    val baseContractType = getClassDeclarationByName(baseContract.canonicalName)!!.asStarProjectedType()
    if (!baseContractType.isAssignableFrom(contract)) {
        throw ProcessingErrorException(invalidResilientContractError("@${annotationType.simpleName}", function, baseContract.canonicalName), function)
    }
    return contract
}

internal fun Resolver.contractField(function: KSFunctionDeclaration, aspectContext: KoraAspect.AspectContext, annotationType: ClassName, baseContract: ClassName): String {
    return aspectContext.fieldFactory.constructorParam(resolveContract(function, annotationType, baseContract), listOf())
}

internal fun resultAssignment(function: KSFunctionDeclaration, superMethod: CodeBlock): CodeBlock {
    return if (function.isVoid()) superMethod else CodeBlock.of("val t = %L", superMethod)
}

internal fun resultExpression(function: KSFunctionDeclaration): CodeBlock {
    return if (function.isVoid()) CodeBlock.of("") else CodeBlock.of("t")
}
