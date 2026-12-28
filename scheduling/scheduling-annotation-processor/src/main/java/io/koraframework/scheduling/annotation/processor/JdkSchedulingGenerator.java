package io.koraframework.scheduling.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.*;

import org.jspecify.annotations.Nullable;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.util.Elements;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

public class JdkSchedulingGenerator {

    private static final String SCHEDULER_TYPE = "jdk";
    public static ClassName scheduleAtFixedRate = ClassName.get("io.koraframework.scheduling.jdk.annotation", "ScheduleJdkAtFixedRate");
    public static ClassName scheduleOnce = ClassName.get("io.koraframework.scheduling.jdk.annotation", "ScheduleJdkOnce");
    public static ClassName scheduleWithFixedDelay = ClassName.get("io.koraframework.scheduling.jdk.annotation", "ScheduleJdkWithFixedDelay");
    public static ClassName scheduleWithCron = ClassName.get("io.koraframework.scheduling.jdk.annotation", "ScheduleJdkWithCron");

    private static final ClassName fixedDelayJobClassName = ClassName.get("io.koraframework.scheduling.jdk.job", "FixedDelayJob");
    private static final ClassName fixedRateJobClassName = ClassName.get("io.koraframework.scheduling.jdk.job", "FixedRateJob");
    private static final ClassName runOnceJobClassName = ClassName.get("io.koraframework.scheduling.jdk.job", "RunOnceJob");
    private static final ClassName cronJobClassName = ClassName.get("io.koraframework.scheduling.jdk.job", "CronJob");
    private static final ClassName schedulingJobConfigClassName = ClassName.get("io.koraframework.scheduling.common", "SchedulingJobConfig");
    private static final ClassName jobTelemetryConfigClassName = ClassName.get("io.koraframework.scheduling.common", "SchedulingJobConfig", "JobTelemetryConfig");
    private static final ClassName schedulingTelemetryClassName = ClassName.get("io.koraframework.scheduling.common.telemetry", "SchedulingTelemetry");
    private static final ClassName schedulingTelemetryFactoryClassName = ClassName.get("io.koraframework.scheduling.common.telemetry", "SchedulingTelemetryFactory");
    private static final ClassName jdkSchedulingExecutor = ClassName.get("io.koraframework.scheduling.jdk", "SchedulingJdkExecutor");
    private final Elements elements;
    private final ProcessingEnvironment processingEnv;

    public JdkSchedulingGenerator(ProcessingEnvironment processingEnv) {
        this.elements = processingEnv.getElementUtils();
        this.processingEnv = processingEnv;
    }

    public void generate(TypeElement type, Element method, TypeSpec.Builder module, SchedulingTrigger trigger) {
        var triggerTypeName = ClassName.get((TypeElement) trigger.triggerAnnotation().getAnnotationType().asElement());
        if (triggerTypeName.equals(scheduleAtFixedRate)) {
            this.generateScheduleAtFixedRate(type, method, module, trigger);
            return;
        }
        if (triggerTypeName.equals(scheduleWithFixedDelay)) {
            this.generateScheduleWithFixedDelay(type, method, module, trigger);
            return;
        }
        if (triggerTypeName.equals(scheduleOnce)) {
            this.generateScheduleOnce(type, method, module, trigger);
            return;
        }
        if (triggerTypeName.equals(scheduleWithCron)) {
            this.generateScheduleWithCron(type, method, module, trigger);
            return;
        }
        throw new IllegalStateException("Unknown trigger type: " + trigger.triggerAnnotation().getAnnotationType());
    }

    private void generateScheduleWithCron(TypeElement type, Element method, TypeSpec.Builder module, SchedulingTrigger trigger) {
        var packageName = this.elements.getPackageOf(type).getQualifiedName().toString();
        var configName = AnnotationUtils.<String>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "config");
        var configClassName = NameUtils.generatedType(type, method.getSimpleName() + "_Config");
        var cron = AnnotationUtils.<String>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "value");
        CronValidator.check(CronValidator.Dialect.JDK, cron, type, method, trigger.triggerAnnotation());
        final CodeBlock settings;

        if (configName == null || configName.isBlank()) {
            if (cron == null || cron.isBlank()) {
                throw new ProcessingErrorException("Either value() or config() annotation parameter must be provided", method, trigger.triggerAnnotation());
            }
            settings = CodeBlock.of("$S, zoneId, true", cron);
        } else {
            var config = TypeSpec.interfaceBuilder(configClassName)
                .addOriginatingElement(method)
                .addAnnotation(AnnotationUtils.generated(JdkSchedulingGenerator.class))
                .addModifiers(Modifier.PUBLIC)
                .addSuperinterface(schedulingJobConfigClassName)
                .addAnnotation(CommonClassNames.configMapperAnnotation);

            if (cron == null || cron.isBlank()) {
                config.addMethod(MethodSpec.methodBuilder("cron")
                    .returns(String.class)
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .build()
                );
            } else {
                config.addMethod(MethodSpec.methodBuilder("cron")
                    .returns(String.class)
                    .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                    .addStatement("return $S", cron)
                    .build()
                );
            }

            module.addMethod(cronConfigComponent(packageName, configClassName, configName, cron));
            CommonUtils.safeWriteTo(this.processingEnv, JavaFile.builder(packageName, config.build()).build());

            settings = CodeBlock.of("config.cron(), zoneId, config.enabled()");
        }

        this.addJobComponents(type, method, module, cronJobClassName, configName, CodeBlock.of("$S, $L", jobName(type, method), settings), SchedulingAnnotationProcessor.zoneIdParameter());
    }

    private void generateScheduleOnce(TypeElement type, Element method, TypeSpec.Builder module, SchedulingTrigger trigger) {
        var packageName = this.elements.getPackageOf(type).getQualifiedName().toString();
        var configName = AnnotationUtils.<String>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "config");
        var configClassName = NameUtils.generatedType(type, method.getSimpleName() + "_Config");
        var delay = AnnotationUtils.<Long>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "delay");
        var unit = AnnotationUtils.<VariableElement>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "unit");
        final CodeBlock settings;

        if (configName.isBlank()) {
            if (delay == null || delay == 0) {
                throw new ProcessingErrorException("Either delay() or config() annotation parameter must be provided", method, trigger.triggerAnnotation());
            }
            settings = CodeBlock.of("$T.of($L, $T.$L), true", Duration.class, delay, ChronoUnit.class, unit);
        } else {
            var config = TypeSpec.interfaceBuilder(configClassName)
                .addOriginatingElement(method)
                .addAnnotation(AnnotationUtils.generated(JdkSchedulingGenerator.class))
                .addModifiers(Modifier.PUBLIC)
                .addSuperinterface(schedulingJobConfigClassName)
                .addAnnotation(CommonClassNames.configMapperAnnotation);

            if (delay == null || delay == 0) {
                config.addMethod(MethodSpec.methodBuilder("delay")
                    .returns(Duration.class)
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .build()
                );
            } else {
                config.addMethod(MethodSpec.methodBuilder("delay")
                    .returns(Duration.class)
                    .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                    .addStatement("return $T.of($L, $T.$L)", Duration.class, delay, ChronoUnit.class, unit)
                    .build()
                );
            }
            module.addMethod(configComponent(packageName, configClassName, configName));
            CommonUtils.safeWriteTo(this.processingEnv, JavaFile.builder(packageName, config.build()).build());

            settings = CodeBlock.of("config.delay(), config.enabled()");
        }

        this.addJobComponents(type, method, module, runOnceJobClassName, configName, settings);
    }

    private void generateScheduleWithFixedDelay(TypeElement type, Element method, TypeSpec.Builder module, SchedulingTrigger trigger) {
        var packageName = this.elements.getPackageOf(type).getQualifiedName().toString();
        var configName = AnnotationUtils.<String>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "config");
        var configClassName = NameUtils.generatedType(type, method.getSimpleName() + "_Config");
        var initialDelay = AnnotationUtils.<Long>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "initialDelay");
        var delay = AnnotationUtils.<Long>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "delay");
        var unit = AnnotationUtils.<VariableElement>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "unit");
        final CodeBlock settings;

        if (configName.isBlank()) {
            if (delay == null || delay == 0) {
                throw new ProcessingErrorException("Either delay() or config() annotation parameter must be provided", method, trigger.triggerAnnotation());
            }
            settings = CodeBlock.of("$T.of($L, $T.$L), $T.of($L, $T.$L), true", Duration.class, initialDelay, ChronoUnit.class, unit, Duration.class, delay, ChronoUnit.class, unit);
        } else {
            var config = TypeSpec.interfaceBuilder(configClassName)
                .addOriginatingElement(method)
                .addAnnotation(AnnotationUtils.generated(JdkSchedulingGenerator.class))
                .addModifiers(Modifier.PUBLIC)
                .addSuperinterface(schedulingJobConfigClassName)
                .addAnnotation(CommonClassNames.configMapperAnnotation);

            if (delay == null || delay == 0) {
                config.addMethod(MethodSpec.methodBuilder("delay")
                    .returns(Duration.class)
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .build()
                );
            } else {
                config.addMethod(MethodSpec.methodBuilder("delay")
                    .returns(Duration.class)
                    .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                    .addStatement("return $T.of($L, $T.$L)", Duration.class, delay, ChronoUnit.class, unit)
                    .build()
                );
            }
            config.addMethod(MethodSpec.methodBuilder("initialDelay")
                .returns(Duration.class)
                .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                .addStatement("return $T.of($L, $T.$L)", Duration.class, initialDelay, ChronoUnit.class, unit)
                .build()
            );
            module.addMethod(configComponent(packageName, configClassName, configName));
            CommonUtils.safeWriteTo(this.processingEnv, JavaFile.builder(packageName, config.build()).build());

            settings = CodeBlock.of("config.initialDelay(), config.delay(), config.enabled()");
        }
        this.addJobComponents(type, method, module, fixedDelayJobClassName, configName, CodeBlock.of("$S, $L", jobName(type, method), settings));
    }

    private void generateScheduleAtFixedRate(TypeElement type, Element method, TypeSpec.Builder module, SchedulingTrigger trigger) {
        var packageName = this.elements.getPackageOf(type).getQualifiedName().toString();
        var configName = AnnotationUtils.<String>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "config");
        var configClassName = NameUtils.generatedType(type, method.getSimpleName() + "_Config");
        var initialDelay = AnnotationUtils.<Long>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "initialDelay");
        var period = AnnotationUtils.<Long>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "period");
        var unit = AnnotationUtils.<VariableElement>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "unit");
        final CodeBlock settings;

        if (configName.isBlank()) {
            if (period == null || period == 0) {
                throw new ProcessingErrorException("Either period() or config() annotation parameter must be provided", method, trigger.triggerAnnotation());
            }
            settings = CodeBlock.of("$T.of($L, $T.$L), $T.of($L, $T.$L), true", Duration.class, initialDelay, ChronoUnit.class, unit, Duration.class, period, ChronoUnit.class, unit);
        } else {
            var config = TypeSpec.interfaceBuilder(configClassName)
                .addOriginatingElement(method)
                .addAnnotation(AnnotationUtils.generated(JdkSchedulingGenerator.class))
                .addModifiers(Modifier.PUBLIC)
                .addSuperinterface(schedulingJobConfigClassName)
                .addAnnotation(CommonClassNames.configMapperAnnotation);
            if (period == null || period == 0) {
                config.addMethod(MethodSpec.methodBuilder("period")
                    .returns(Duration.class)
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .build()
                );
            } else {
                config.addMethod(MethodSpec.methodBuilder("period")
                    .returns(Duration.class)
                    .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                    .addStatement("return $T.of($L, $T.$L)", Duration.class, period, ChronoUnit.class, unit)
                    .build()
                );
            }
            config.addMethod(MethodSpec.methodBuilder("initialDelay")
                .returns(Duration.class)
                .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
                .addStatement("return $T.of($L, $T.$L)", Duration.class, initialDelay, ChronoUnit.class, unit)
                .build()
            );
            module.addMethod(configComponent(packageName, configClassName, configName));
            CommonUtils.safeWriteTo(this.processingEnv, JavaFile.builder(packageName, config.build()).build());

            settings = CodeBlock.of("config.initialDelay(), config.period(), config.enabled()");
        }
        this.addJobComponents(type, method, module, fixedRateJobClassName, configName, CodeBlock.of("$S, $L", jobName(type, method), settings));
    }

    private static String jobName(TypeElement type, Element method) {
        return type.getQualifiedName() + "#" + method.getSimpleName();
    }

    /**
     * The job takes its telemetry and settings as {@code ValueOf}, so a graph refresh that changes them does not recreate it.
     * They are components of their own: the graph finds out which of them has changed, and invalid settings fail the refresh.
     */
    private void addJobComponents(TypeElement type, Element method, TypeSpec.Builder module, ClassName jobClassName, @Nullable String configName, CodeBlock settings, ParameterSpec... settingsParameters) {
        var packageName = this.elements.getPackageOf(type).getQualifiedName().toString();
        var tagName = NameUtils.generatedType(type, method.getSimpleName() + "_Tag");
        var tag = TagUtils.makeAnnotationSpec(ClassName.get(packageName, SchedulingAnnotationProcessor.moduleName(type), tagName));
        module.addType(TypeSpec.classBuilder(tagName).addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL).build());

        var telemetryMethod = MethodSpec.methodBuilder(NameUtils.generatedType(type, method.getSimpleName() + "_Telemetry"))
            .addModifiers(Modifier.DEFAULT, Modifier.PUBLIC)
            .addAnnotation(tag)
            .addParameter(schedulingTelemetryFactoryClassName, "telemetryFactory")
            .returns(schedulingTelemetryClassName);
        var settingsClassName = jobClassName.nestedClass("Settings");
        var settingsMethod = MethodSpec.methodBuilder(NameUtils.generatedType(type, method.getSimpleName() + "_Settings"))
            .addModifiers(Modifier.DEFAULT, Modifier.PUBLIC)
            .addAnnotation(tag)
            .addParameters(List.of(settingsParameters))
            .addStatement("return new $T($L)", settingsClassName, settings)
            .returns(settingsClassName);
        if (configName == null || configName.isBlank()) {
            telemetryMethod.addStatement("return telemetryFactory.get($S, null, null, $T.class, $S)", SCHEDULER_TYPE, type, method.getSimpleName());
        } else {
            var config = ParameterSpec.builder(ClassName.get(packageName, NameUtils.generatedType(type, method.getSimpleName() + "_Config")), "config").build();
            telemetryMethod.addParameter(config)
                .addStatement("return telemetryFactory.get($S, $S, config.telemetry(), $T.class, $S)", SCHEDULER_TYPE, configName, type, method.getSimpleName());
            settingsMethod.addParameter(config);
        }

        module.addMethod(telemetryMethod.build());
        module.addMethod(settingsMethod.build());
        module.addMethod(MethodSpec.methodBuilder(NameUtils.generatedType(type, method.getSimpleName() + "_Job"))
            .addModifiers(Modifier.DEFAULT, Modifier.PUBLIC)
            .addAnnotation(CommonClassNames.root)
            .addAnnotations(SchedulingAnnotationProcessor.conditionalOf(type))
            .addParameter(ParameterSpec.builder(ParameterizedTypeName.get(CommonClassNames.valueOf, schedulingTelemetryClassName), "telemetry").addAnnotation(tag).build())
            .addParameter(jdkSchedulingExecutor, "service")
            .addParameter(ParameterizedTypeName.get(CommonClassNames.valueOf, TypeName.get(type.asType())), "object")
            .addParameter(ParameterSpec.builder(ParameterizedTypeName.get(CommonClassNames.valueOf, settingsClassName), "settings").addAnnotation(tag).build())
            .addStatement("return new $T(telemetry, service, () -> object.get().$N(), settings)", jobClassName, method.getSimpleName())
            .returns(jobClassName)
            .build());
    }

    private static MethodSpec configComponent(String packageName, String configClassName, String configPath) {
        return MethodSpec.methodBuilder(configClassName)
            .addModifiers(Modifier.DEFAULT, Modifier.PUBLIC)
            .addParameter(CommonClassNames.config, "config")
            .addParameter(
                ParameterizedTypeName.get(
                    ClassName.get("io.koraframework.config.common.mapper", "ConfigValueMapper"),
                    ClassName.get(packageName, configClassName)
                ),
                "mapper"
            )
            .addStatement("return mapper.mapOrThrow(config.get($S))", configPath)
            .returns(ClassName.get(packageName, configClassName))
            .build();

    }

    private static MethodSpec cronConfigComponent(String packageName, String configClassName, String configPath, String defaultCron) {
        var configType = ClassName.get(packageName, configClassName);
        var method = MethodSpec.methodBuilder(configClassName)
            .addModifiers(Modifier.DEFAULT, Modifier.PUBLIC)
            .addParameter(CommonClassNames.config, "config")
            .addParameter(ParameterizedTypeName.get(CommonClassNames.configValueMapper, configType), "mapper")
            .returns(configType)
            .addStatement("var value = config.get($S)", configPath);

        if (defaultCron != null && !defaultCron.isBlank()) {
            method.beginControlFlow("if (value instanceof $T.NullValue)", CommonClassNames.configValue)
                .addCode("return mapper.mapOrThrow($>\n")
                .addCode("new $T.ObjectValue(value.origin(), $T.of($S, new $T.StringValue(value.origin(), $S)))", CommonClassNames.configValue, Map.class, "cron", CommonClassNames.configValue, defaultCron)
                .addCode("$<\n);\n")
                .endControlFlow();
        }
        method.beginControlFlow("if (value instanceof $T.StringValue str)", CommonClassNames.configValue)
            .addStatement("var cron = str.value()")
            .addCode("return mapper.mapOrThrow($>\n")
            .addCode("new $T.ObjectValue(value.origin(), $T.of($S, new $T.StringValue(value.origin(), cron)))", CommonClassNames.configValue, Map.class, "cron", CommonClassNames.configValue)
            .addCode("$<\n);\n")
            .nextControlFlow("else if (value instanceof $T.ObjectValue obj)", CommonClassNames.configValue)
            .addStatement("return mapper.mapOrThrow(obj)")
            .nextControlFlow("else")
            .addStatement("throw $T.unexpectedValueType(value, $T.StringValue.class)", CommonClassNames.configValueException, CommonClassNames.configValue)
            .endControlFlow();
        return method.build();
    }
}
