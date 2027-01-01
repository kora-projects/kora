package io.koraframework.scheduling.symbol.processor

import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.writeTo
import io.koraframework.ksp.common.AnnotationUtils.findEnumValue
import io.koraframework.ksp.common.AnnotationUtils.findValue
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.exception.ProcessingErrorException
import io.koraframework.ksp.common.generatedClass
import java.time.Duration

class JdkSchedulingGenerator(val environment: SymbolProcessorEnvironment) {

    private val schedulerType = "jdk"

    companion object {
        val scheduleOnce = ClassName("io.koraframework.scheduling.jdk.annotation", "ScheduleJdkOnce")
        val scheduleWithCron = ClassName("io.koraframework.scheduling.jdk.annotation", "ScheduleJdkWithCron")
        val scheduleAtFixedRate = ClassName("io.koraframework.scheduling.jdk.annotation", "ScheduleJdkAtFixedRate")
        val scheduleWithFixedDelay = ClassName("io.koraframework.scheduling.jdk.annotation", "ScheduleJdkWithFixedDelay")
    }

    private val fixedDelayJobClassName = ClassName("io.koraframework.scheduling.jdk.job", "FixedDelayJob")
    private val fixedRateJobClassName = ClassName("io.koraframework.scheduling.jdk.job", "FixedRateJob")
    private val runOnceJobClassName = ClassName("io.koraframework.scheduling.jdk.job", "RunOnceJob")
    private val cronJobClassName = ClassName("io.koraframework.scheduling.jdk.job", "CronJob")
    private val jdkSchedulingExecutor = ClassName("io.koraframework.scheduling.jdk", "SchedulingJdkExecutor")
    private val schedulingTelemetryFactoryClassName = ClassName("io.koraframework.scheduling.common.telemetry", "SchedulingTelemetryFactory")
    private val jobTelemetryConfigClassName = ClassName("io.koraframework.scheduling.common", "SchedulingJobConfig", "JobTelemetryConfig")

    fun generate(type: KSClassDeclaration, function: KSFunctionDeclaration, builder: TypeSpec.Builder, trigger: SchedulingTrigger) {
        when (val annotationType = trigger.annotation.annotationType.resolve().toClassName()) {
            scheduleAtFixedRate -> this.generateDurationSchedule(type, function, builder, trigger, fixedRateJobClassName, "period", listOf("initialDelay"))
            scheduleWithFixedDelay -> this.generateDurationSchedule(type, function, builder, trigger, fixedDelayJobClassName, "delay", listOf("initialDelay"))
            scheduleOnce -> this.generateDurationSchedule(type, function, builder, trigger, runOnceJobClassName, "delay", listOf())
            scheduleWithCron -> this.generateScheduleWithCron(type, function, builder, trigger)
            else -> throw IllegalStateException("Kora internal error: unsupported JDK scheduling annotation '$annotationType' on '${type.qualifiedName?.asString()}#${function.simpleName.asString()}()'")
        }
    }

    private fun generateScheduleWithCron(type: KSClassDeclaration, function: KSFunctionDeclaration, builder: TypeSpec.Builder, trigger: SchedulingTrigger) {
        val packageName = type.packageName.asString()
        val configName = trigger.annotation.findValue<String>("config")
        val typeClassName = type.toClassName()
        val cron = trigger.annotation.findValue<String>("value")
        CronValidator.check(CronValidator.Dialect.JDK, cron, type, function)
        val componentFunction = component(type, function, cronJobClassName)
            .addParameter(zoneIdParameter())

        if (configName.isNullOrBlank()) {
            if (cron.isNullOrBlank()) {
                throw ProcessingErrorException(missingSchedulingParameterError("ScheduleJdkWithCron", function, "value", "config"), function)
            }
            componentFunction
                .addStatement("val telemetry = telemetryFactory.get(%S, null, null, %T::class.java, %S)", schedulerType, typeClassName, function.simpleName.getShortName())
                .addStatement("val cron = %S", cron)
        } else {
            val configType = schedulingConfigType(JdkSchedulingGenerator::class, type, function, "Config")
                .addFunction(cronFunction(cron ?: ""))
                .build()
            FileSpec.get(packageName, configType).writeTo(environment.codeGenerator, false, listOf(type.containingFile!!))

            componentFunction
                .addParameter("config", ClassName(packageName, configType.name!!))
                .addStatement("val telemetry = telemetryFactory.get(%S, %S, config.telemetry(), %T::class.java, %S)", schedulerType, configName, typeClassName, function.simpleName.getShortName())
                .addStatement("val cron = config.cron()")
            builder.addFunction(cronConfigComponent(packageName, configType.name!!, configName, cron ?: ""))
        }
        componentFunction
            .addStatement("return %T(telemetry, service, { target.get().%N() }, cron, zoneId, %L)", cronJobClassName, function.simpleName.getShortName(), if (configName.isNullOrBlank()) "true" else "config.enabled()")
        builder.addFunction(componentFunction.build())
    }


    private fun generateDurationSchedule(
        type: KSClassDeclaration,
        function: KSFunctionDeclaration,
        builder: TypeSpec.Builder,
        trigger: SchedulingTrigger,
        jobClassName: ClassName,
        requiredParameter: String,
        optionalParameters: List<String>
    ) {
        val packageName = type.packageName.asString()
        val configName = trigger.annotation.findValue<String>("config")
        val typeClassName = type.toClassName()
        val optionalValues = optionalParameters.map { it to (trigger.annotation.findValue<Long>(it) ?: 0) }
        val required = trigger.annotation.findValue<Long>(requiredParameter)
        val unit = trigger.annotation.findEnumValue("unit")!!
        val componentFunction = component(type, function, jobClassName)

        if (configName.isNullOrBlank()) {
            if (required == null || required == 0L) {
                val annotationName = trigger.annotation.annotationType.resolve().toClassName().simpleName
                throw ProcessingErrorException(missingSchedulingParameterError(annotationName, function, requiredParameter, "config"), function)
            }
            val telemetry = CodeBlock.of("val telemetry = telemetryFactory.get(%S, null, null, %T::class.java, %S)", schedulerType, typeClassName, function.simpleName.getShortName())
            val durations = (optionalValues + (requiredParameter to required)).map { (parameter, value) ->
                CodeBlock.of("val %L = %T.of(%L, %L)", parameter, Duration::class, value, unit)
            }
            val statements = if (jobClassName == fixedRateJobClassName) durations + telemetry else listOf(telemetry) + durations
            for (statement in statements) {
                componentFunction.addStatement("%L", statement)
            }
        } else {
            val defaults = listOf(requiredParameter to required) + optionalValues
            val configType = schedulingConfigType(JdkSchedulingGenerator::class, type, function, "Config")
                .addFunctions(defaults.map { (parameter, value) -> durationFunction(parameter, value, unit) })
                .build()
            FileSpec.get(packageName, configType).writeTo(environment.codeGenerator, false, listOf(type.containingFile!!))

            componentFunction
                .addParameter("config", ClassName(packageName, configType.name!!))
                .addStatement("val telemetry = telemetryFactory.get(%S, %S, config.telemetry(), %T::class.java, %S)", schedulerType, configName, typeClassName, function.simpleName.getShortName())
            for ((parameter, _) in defaults) {
                componentFunction.addStatement("val %L = config.%L()", parameter, parameter)
            }
            builder.addFunction(configComponent(packageName, configType.name!!, configName))
        }
        val arguments = (optionalParameters + requiredParameter).joinToString(", ")
        componentFunction
            .addStatement("return %T(telemetry, service, { target.get().%N() }, %L, %L)", jobClassName, function.simpleName.getShortName(), arguments, if (configName.isNullOrBlank()) "true" else "config.enabled()")
        builder.addFunction(componentFunction.build())
    }

    private fun component(type: KSClassDeclaration, function: KSFunctionDeclaration, jobClassName: ClassName): FunSpec.Builder {
        val jobFunName = type.generatedClass(function.simpleName.getShortName() + "_Job")
        return FunSpec.builder(jobFunName)
            .addParameter("telemetryFactory", schedulingTelemetryFactoryClassName)
            .addParameter("service", jdkSchedulingExecutor)
            .addParameter("target", CommonClassNames.valueOf.parameterizedBy(type.toClassName()))
            .returns(jobClassName)
            .addAnnotation(CommonClassNames.root)
            .addAnnotations(conditionalOf(type))
    }

    private fun configComponent(packageName: String, configClassName: String, configPath: String) = FunSpec.builder(configClassName)
        .addParameter("config", CommonClassNames.config)
        .addParameter(
            "mapper", CommonClassNames.configValueMapper
                .parameterizedBy(ClassName(packageName, configClassName))
        )
        .addStatement("return mapper.mapOrThrow(config.get(%S))", configPath)
        .returns(ClassName(packageName, configClassName))
        .build()

    private fun cronConfigComponent(packageName: String, configClassName: String, configPath: String, defaultCron: String) = FunSpec.builder(configClassName)
        .addParameter("config", CommonClassNames.config)
        .addParameter("mapper", CommonClassNames.configValueMapper.parameterizedBy(ClassName(packageName, configClassName)))
        .addStatement("val value = config.get(%S)", configPath)
        .apply {
            if (defaultCron.isNotBlank()) {
                controlFlow("if (value is %T.NullValue)", CommonClassNames.configValue) {
                    addCode("return mapper.mapOrThrow(\n")
                    addCode("  %T.ObjectValue(value.origin(), mapOf(%S to %T.StringValue(value.origin(), %S)))\n", CommonClassNames.configValue, "cron", CommonClassNames.configValue, defaultCron)
                    addCode(")!!\n")
                }
            }
        }
        .controlFlow("if (value is %T.ObjectValue)", CommonClassNames.configValue) {
            addStatement("return mapper.mapOrThrow(value)!!")
        }
        .controlFlow("if (value is %T.StringValue)", CommonClassNames.configValue) {
            addCode("return mapper.mapOrThrow(\n")
            addCode("  %T.ObjectValue(value.origin(), mapOf(%S to %T.StringValue(value.origin(), value.value())))\n", CommonClassNames.configValue, "cron", CommonClassNames.configValue)
            addCode(")!!\n")
            nextControlFlow("else")
            addStatement(
                "throw %T.unexpectedValueType(value, %T.StringValue::class.java)",
                ClassName("io.koraframework.config.common.exception", "ConfigValueException"),
                CommonClassNames.configValue
            )
        }
        .returns(ClassName(packageName, configClassName))
        .build()

    private fun missingSchedulingParameterError(
        annotationName: String,
        function: KSFunctionDeclaration,
        directParameter: String,
        configParameter: String
    ): String {
        return """
            Invalid `@$annotationName` configuration on `${function.qualifiedName?.asString()}`.

            The annotation must define either `$directParameter` directly or `$configParameter` with a config path.
            A zero or blank `$directParameter` is treated as missing.

            Fix: set `$directParameter` on the annotation, or set `$configParameter` and provide scheduling settings in application config.
        """.trimIndent()
    }
}
