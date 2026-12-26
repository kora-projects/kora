package io.koraframework.scheduling.symbol.processor

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.ksp.toAnnotationSpec
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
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

internal fun cronConfigComponent(packageName: String, configClassName: String, configPath: String, defaultCron: String) = FunSpec.builder(configClassName)
    .addParameter("config", CommonClassNames.config)
    .addParameter("mapper", CommonClassNames.configValueMapper.parameterizedBy(ClassName(packageName, configClassName)))
    .addStatement("val value = config.get(%S)", configPath)
    .apply {
        if (defaultCron.isNotBlank()) {
            controlFlow("if (value is %T.NullValue)", CommonClassNames.configValue) {
                addCode("return mapper.mapOrThrow(\n")
                addCode("  %T.ObjectValue(value.origin(), mapOf(%S to %T.StringValue(value.origin(), %S)))\n", CommonClassNames.configValue, "cron", CommonClassNames.configValue, defaultCron)
                addCode(")\n")
            }
        }
    }
    .controlFlow("if (value is %T.ObjectValue)", CommonClassNames.configValue) {
        addStatement("return mapper.mapOrThrow(value)")
    }
    .controlFlow("if (value is %T.StringValue)", CommonClassNames.configValue) {
        addCode("return mapper.mapOrThrow(\n")
        addCode("  %T.ObjectValue(value.origin(), mapOf(%S to %T.StringValue(value.origin(), value.value())))\n", CommonClassNames.configValue, "cron", CommonClassNames.configValue)
        addCode(")\n")
        nextControlFlow("else")
        addStatement("throw %T.unexpectedValueType(value, %T.StringValue::class.java)", CommonClassNames.configValueException, CommonClassNames.configValue)
    }
    .returns(ClassName(packageName, configClassName))
    .build()
