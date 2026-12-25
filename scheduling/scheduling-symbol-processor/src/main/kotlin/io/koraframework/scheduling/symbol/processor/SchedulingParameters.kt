package io.koraframework.scheduling.symbol.processor

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.ksp.toAnnotationSpec
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.TagUtils.addTag
import io.koraframework.ksp.common.generatedClassName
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

internal data class ConfigParameter(val name: String, val type: TypeName, val defaultValue: CodeBlock?)

internal fun cronConfigParameter(defaultCron: String?) = ConfigParameter("cron", STRING, defaultCron?.ifBlank { null }?.let { CodeBlock.of("%S", it) })

internal fun configType(
    generator: KClass<*>,
    type: KSClassDeclaration,
    function: KSFunctionDeclaration,
    suffix: String,
    vararg params: ConfigParameter
): TypeSpec {
    val configType = TypeSpec.interfaceBuilder(type.generatedClassName(function.simpleName.getShortName() + suffix))
        .addAnnotation(CommonClassNames.configMapperAnnotation)
        .generated(generator)
        .addSuperinterface(schedulingJobConfigClassName)
    for (param in params) {
        val method = FunSpec.builder(param.name).returns(param.type)
        if (param.defaultValue == null) {
            method.addModifiers(KModifier.ABSTRACT)
        } else {
            method.addStatement("return %L", param.defaultValue)
        }
        configType.addFunction(method.build())
    }
    return configType.build()
}
