package io.koraframework.scheduling.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonClassNames;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Map;

final class SchedulingConfigs {

    private static final ClassName schedulingJobConfigClassName = ClassName.get("io.koraframework.scheduling.common", "SchedulingJobConfig");

    private SchedulingConfigs() {}

    static TypeSpec.Builder configType(Class<?> generator, Element method, String configClassName) {
        return TypeSpec.interfaceBuilder(configClassName)
            .addOriginatingElement(method)
            .addAnnotation(AnnotationUtils.generated(generator))
            .addModifiers(Modifier.PUBLIC)
            .addSuperinterface(schedulingJobConfigClassName)
            .addAnnotation(CommonClassNames.configMapperAnnotation);
    }

    static MethodSpec cronMethod(String defaultCron) {
        var method = MethodSpec.methodBuilder("cron").returns(String.class);
        if (defaultCron == null || defaultCron.isBlank()) {
            return method.addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT).build();
        }
        return method.addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .addStatement("return $S", defaultCron)
            .build();
    }

    static MethodSpec requiredDurationMethod(String name, Long defaultValue, VariableElement unit) {
        if (defaultValue == null || defaultValue == 0) {
            return MethodSpec.methodBuilder(name)
                .returns(Duration.class)
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .build();
        }
        return durationMethod(name, defaultValue, unit);
    }

    static MethodSpec durationMethod(String name, Long defaultValue, VariableElement unit) {
        return MethodSpec.methodBuilder(name)
            .returns(Duration.class)
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .addStatement("return $T.of($L, $T.$L)", Duration.class, defaultValue, ChronoUnit.class, unit)
            .build();
    }

    static MethodSpec cronConfigComponent(String packageName, String configClassName, String mapperName, String configPath, String defaultCron) {
        var configType = ClassName.get(packageName, configClassName);
        var method = MethodSpec.methodBuilder(configClassName)
            .addModifiers(Modifier.DEFAULT, Modifier.PUBLIC)
            .addParameter(CommonClassNames.config, "config")
            .addParameter(ParameterizedTypeName.get(CommonClassNames.configValueMapper, configType), mapperName)
            .returns(configType)
            .addStatement("var value = config.get($S)", configPath);

        if (defaultCron != null && !defaultCron.isBlank()) {
            method.beginControlFlow("if (value instanceof $T.NullValue)", CommonClassNames.configValue)
                .addCode("return $N.mapOrThrow($>\n", mapperName)
                .addCode("new $T.ObjectValue(value.origin(), $T.of($S, new $T.StringValue(value.origin(), $S)))", CommonClassNames.configValue, Map.class, "cron", CommonClassNames.configValue, defaultCron)
                .addCode("$<\n);\n")
                .endControlFlow();
        }
        method.beginControlFlow("if (value instanceof $T.StringValue str)", CommonClassNames.configValue)
            .addStatement("var cron = str.value()")
            .addCode("return $N.mapOrThrow($>\n", mapperName)
            .addCode("new $T.ObjectValue(value.origin(), $T.of($S, new $T.StringValue(value.origin(), cron)))", CommonClassNames.configValue, Map.class, "cron", CommonClassNames.configValue)
            .addCode("$<\n);\n")
            .nextControlFlow("else if (value instanceof $T.ObjectValue obj)", CommonClassNames.configValue)
            .addStatement("return $N.mapOrThrow(obj)", mapperName)
            .nextControlFlow("else")
            .addStatement("throw $T.unexpectedValueType(value, $T.StringValue.class)", CommonClassNames.configValueException, CommonClassNames.configValue)
            .endControlFlow();
        return method.build();
    }
}
