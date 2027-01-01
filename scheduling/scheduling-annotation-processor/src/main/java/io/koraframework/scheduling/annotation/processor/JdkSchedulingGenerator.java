package io.koraframework.scheduling.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.*;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.util.Elements;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Stream;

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
    private static final ClassName jobTelemetryConfigClassName = ClassName.get("io.koraframework.scheduling.common", "SchedulingJobConfig", "JobTelemetryConfig");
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
            this.generateDurationSchedule(type, method, module, trigger, fixedRateJobClassName, "period", List.of("initialDelay"));
            return;
        }
        if (triggerTypeName.equals(scheduleWithFixedDelay)) {
            this.generateDurationSchedule(type, method, module, trigger, fixedDelayJobClassName, "delay", List.of("initialDelay"));
            return;
        }
        if (triggerTypeName.equals(scheduleOnce)) {
            this.generateDurationSchedule(type, method, module, trigger, runOnceJobClassName, "delay", List.of());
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
        var componentMethod = component(type, method, cronJobClassName)
            .addParameter(SchedulingAnnotationProcessor.zoneIdParameter());

        if (configName == null || configName.isBlank()) {
            if (cron == null || cron.isBlank()) {
                throw new ProcessingErrorException("Either value() or config() annotation parameter must be provided", method, trigger.triggerAnnotation());
            }
            componentMethod
                .addStatement("var telemetry = telemetryFactory.get($S, null, null, $T.class, $S)", SCHEDULER_TYPE, type, method.getSimpleName())
                .addStatement("var cron = $S", cron);
        } else {
            var config = SchedulingConfigs.configType(JdkSchedulingGenerator.class, method, configClassName)
                .addMethod(SchedulingConfigs.cronMethod(cron));

            module.addMethod(SchedulingConfigs.cronConfigComponent(packageName, configClassName, configName, cron, "mapper"));
            CommonUtils.safeWriteTo(this.processingEnv, JavaFile.builder(packageName, config.build()).build());

            componentMethod.addParameter(ClassName.get(packageName, configClassName), "config");
            componentMethod.addStatement("var telemetry = telemetryFactory.get($S, $S, config.telemetry(), $T.class, $S)", SCHEDULER_TYPE, configName, type, method.getSimpleName());
            componentMethod.addStatement("var cron = config.cron()");
        }

        componentMethod.addStatement("return new $T(telemetry, service, () -> object.get().$N(), cron, zoneId, $L)", cronJobClassName, method.getSimpleName(),
            configName == null || configName.isBlank() ? "true" : "config.enabled()");
        module.addMethod(componentMethod.build());
    }

    private void generateDurationSchedule(TypeElement type, Element method, TypeSpec.Builder module, SchedulingTrigger trigger, ClassName jobClassName, String requiredParameter, List<String> optionalParameters) {
        var packageName = this.elements.getPackageOf(type).getQualifiedName().toString();
        var configName = AnnotationUtils.<String>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "config");
        var configClassName = NameUtils.generatedType(type, method.getSimpleName() + "_Config");
        var required = AnnotationUtils.<Long>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), requiredParameter);
        var unit = AnnotationUtils.<VariableElement>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), "unit");
        var componentMethod = component(type, method, jobClassName);
        var parameters = Stream.concat(optionalParameters.stream(), Stream.of(requiredParameter)).toList();

        if (configName.isEmpty()) {
            if (required == null || required == 0) {
                throw new ProcessingErrorException("Either " + requiredParameter + "() or config() annotation parameter must be provided", method, trigger.triggerAnnotation());
            }
            componentMethod.addStatement("var telemetry = telemetryFactory.get($S, null, null, $T.class, $S)", SCHEDULER_TYPE, type, method.getSimpleName());
            for (var parameter : parameters) {
                componentMethod.addStatement("var $L = $T.of($L, $T.$L)", parameter, Duration.class, AnnotationUtils.<Long>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), parameter), ChronoUnit.class, unit);
            }
        } else {
            var config = SchedulingConfigs.configType(JdkSchedulingGenerator.class, method, configClassName)
                .addMethod(SchedulingConfigs.requiredDurationMethod(requiredParameter, required, unit));
            for (var parameter : optionalParameters) {
                config.addMethod(SchedulingConfigs.durationMethod(parameter, AnnotationUtils.<Long>parseAnnotationValue(this.elements, trigger.triggerAnnotation(), parameter), unit));
            }
            module.addMethod(configComponent(packageName, configClassName, configName));
            CommonUtils.safeWriteTo(this.processingEnv, JavaFile.builder(packageName, config.build()).build());

            componentMethod.addParameter(ClassName.get(packageName, configClassName), "config");
            componentMethod.addStatement("var telemetry = telemetryFactory.get($S, $S, config.telemetry(), $T.class, $S)", SCHEDULER_TYPE, configName, type, method.getSimpleName());
            for (var parameter : parameters) {
                componentMethod.addStatement("var $L = config.$L()", parameter, parameter);
            }
        }
        componentMethod.addStatement("return new $T(telemetry, service, () -> object.get().$N(), $L, $L)", jobClassName, method.getSimpleName(), String.join(", ", parameters),
            configName.isEmpty() ? "true" : "config.enabled()");
        module.addMethod(componentMethod.build());
    }

    private MethodSpec.Builder component(TypeElement type, Element method, ClassName jobClassName) {
        return MethodSpec.methodBuilder(NameUtils.generatedType(type, method.getSimpleName() + "_Job"))
            .addModifiers(Modifier.DEFAULT, Modifier.PUBLIC)
            .addParameter(schedulingTelemetryFactoryClassName, "telemetryFactory")
            .addParameter(jdkSchedulingExecutor, "service")
            .addParameter(ParameterizedTypeName.get(CommonClassNames.valueOf, TypeName.get(type.asType())), "object")
            .returns(jobClassName)
            .addAnnotation(CommonClassNames.root)
            .addAnnotations(SchedulingAnnotationProcessor.conditionalOf(type));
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
}
