package io.koraframework.scheduling.symbol.processor

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.ksp.toAnnotationSpec
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.TagUtils.addTag
import io.koraframework.ksp.common.generatedClass
import java.time.Duration
import java.time.ZoneId
import kotlin.reflect.KClass

private val schedulingJobConfigClassName = ClassName("io.koraframework.scheduling.common", "SchedulingJobConfig")
private val schedulingModuleClassName = ClassName("io.koraframework.scheduling.common", "SchedulingModule")

/**
 * Optional time zone of CRON jobs: a [ZoneId] component tagged with `SchedulingModule`, the JVM default time zone when absent.
 */
internal fun zoneIdParameter(): ParameterSpec = ParameterSpec.builder("zoneId", ZoneId::class.asClassName().copy(nullable = true))
    .addTag(schedulingModuleClassName)
    .build()

/**
 * The job component of a `@Conditional` component exists under the same condition, otherwise it is scheduled
 * and fails on every execution, or fails the graph, when the condition is not met.
 */
internal fun conditionalOf(type: KSClassDeclaration): List<AnnotationSpec> = listOfNotNull(
    type.findAnnotation(CommonClassNames.conditional)?.toAnnotationSpec()
)

internal fun schedulingConfigType(generator: KClass<*>, type: KSClassDeclaration, function: KSFunctionDeclaration, suffix: String): TypeSpec.Builder {
    val configClassName = type.generatedClass(function.simpleName.getShortName() + "_" + suffix)
    return TypeSpec.interfaceBuilder(configClassName)
        .addAnnotation(CommonClassNames.configMapperAnnotation)
        .generated(generator)
        .addSuperinterface(schedulingJobConfigClassName)
}

internal fun cronFunction(defaultCron: String): FunSpec {
    val function = FunSpec.builder("cron").returns(STRING)
    if (defaultCron.isBlank()) {
        return function.addModifiers(KModifier.ABSTRACT).build()
    }
    return function.addStatement("return %S", defaultCron).build()
}

internal fun durationFunction(name: String, defaultValue: Long?, unit: ClassName): FunSpec {
    val function = FunSpec.builder(name).returns(Duration::class)
    if (defaultValue != null) {
        function.addStatement("return %T.of(%L, %L)", Duration::class, defaultValue, unit)
    }
    return function.build()
}
