package io.koraframework.scheduling.annotation.processor;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.TypeSpec;
import io.koraframework.annotation.processor.common.*;

import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class SchedulingAnnotationProcessor extends AbstractKoraProcessor {

    private static final Map<SchedulerType, List<ClassName>> TRIGGER_TYPES = Map.of(
        SchedulerType.JDK, List.of(
            JdkSchedulingGenerator.scheduleOnce,
            JdkSchedulingGenerator.scheduleAtFixedRate,
            JdkSchedulingGenerator.scheduleWithFixedDelay,
            JdkSchedulingGenerator.scheduleWithCron
        ),
        SchedulerType.QUARTZ, List.of(
            QuartzSchedulingGenerator.scheduleWithCron,
            QuartzSchedulingGenerator.scheduleWithTrigger
        ),
        SchedulerType.DB, List.of(
            DbSchedulingGenerator.scheduleWithCron,
            DbSchedulingGenerator.scheduleWithFixedDelay,
            DbSchedulingGenerator.scheduleOnce
        )
    );

    private static final Set<ClassName> TRIGGERS = Set.of(
        JdkSchedulingGenerator.scheduleOnce,
        JdkSchedulingGenerator.scheduleAtFixedRate,
        JdkSchedulingGenerator.scheduleWithFixedDelay,
        JdkSchedulingGenerator.scheduleWithCron,
        QuartzSchedulingGenerator.scheduleWithCron,
        QuartzSchedulingGenerator.scheduleWithTrigger,
        DbSchedulingGenerator.scheduleWithCron,
        DbSchedulingGenerator.scheduleWithFixedDelay,
        DbSchedulingGenerator.scheduleOnce);

    private static final ClassName schedulingModuleClassName = ClassName.get("io.koraframework.scheduling.common", "SchedulingModule");

    /**
     * Optional time zone of CRON jobs: a {@code ZoneId} component tagged with {@code SchedulingModule}, the JVM default time zone when absent.
     * The job component of a {@code @Conditional} component exists under the same condition, otherwise it is scheduled
     * and fails on every execution, or fails the graph, when the condition is not met.
     */
    static List<AnnotationSpec> conditionalOf(TypeElement type) {
        var conditional = AnnotationUtils.findAnnotation(type, CommonClassNames.conditional);
        return conditional == null ? List.of() : List.of(AnnotationSpec.get(conditional));
    }

    static ParameterSpec zoneIdParameter() {
        return ParameterSpec.builder(ClassName.get(ZoneId.class), "zoneId")
            .addAnnotation(TagUtils.makeAnnotationSpec(schedulingModuleClassName))
            .addAnnotation(CommonClassNames.nullableAnnotation)
            .build();
    }

    private JdkSchedulingGenerator jdkGenerator;
    private QuartzSchedulingGenerator quartzGenerator;
    private DbSchedulingGenerator dbGenerator;

    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return TRIGGERS;
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.jdkGenerator = new JdkSchedulingGenerator(processingEnv);
        this.quartzGenerator = new QuartzSchedulingGenerator(processingEnv);
        this.dbGenerator = new DbSchedulingGenerator(processingEnv);
    }

    @Override
    public void process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv, Map<ClassName, List<AnnotatedElement>> annotatedElements) {
        var triggers = annotations.stream()
            .filter(te -> {
                for (var trigger : SchedulingAnnotationProcessor.TRIGGERS) {
                    if (te.getQualifiedName().contentEquals(trigger.canonicalName())) {
                        return true;
                    }
                }
                return false;
            })
            .toArray(TypeElement[]::new);
        var scheduledMethods = roundEnv.getElementsAnnotatedWithAny(triggers);
        var scheduledTypes = scheduledMethods.stream().collect(Collectors.groupingBy(e -> {
            var type = (TypeElement) e.getEnclosingElement();
            return type.getQualifiedName().toString();
        }));

        for (var entry : scheduledTypes.entrySet()) {
            var methods = entry.getValue();
            var type = (TypeElement) entry.getValue().getFirst().getEnclosingElement();
            try {
                this.generateModule(type, methods);
            } catch (ProcessingErrorException e) {
                e.printError(this.processingEnv);
            }
        }
    }

    private void generateModule(TypeElement type, List<? extends Element> methods) {
        var module = TypeSpec.interfaceBuilder(NameUtils.generatedType(type, "SchedulingModule"))
            .addOriginatingElement(type)
            .addAnnotation(AnnotationUtils.generated(SchedulingAnnotationProcessor.class))
            .addAnnotation(CommonClassNames.module)
            .addModifiers(Modifier.PUBLIC);
        for (var method : methods) {
            var m = (ExecutableElement) method;
            var trigger = this.parseSchedulerType(method);
            this.validateMethod(type, m, trigger.schedulerType());
            switch (trigger.schedulerType()) {
                case JDK -> this.jdkGenerator.generate(type, method, module, trigger);
                case QUARTZ -> this.quartzGenerator.generate(type, m, module, trigger);
                case DB -> this.dbGenerator.generate(type, method, module, trigger);
            }
        }
        var packageName = elements.getPackageOf(type).getQualifiedName().toString();
        var moduleFile = JavaFile.builder(packageName, module.build());
        CommonUtils.safeWriteTo(this.processingEnv, moduleFile.build());
    }

    private void validateMethod(TypeElement type, ExecutableElement method, SchedulerType schedulerType) {
        if (method.getModifiers().contains(Modifier.PRIVATE) || !this.hasCallableParameters(method, schedulerType)) {
            var allowedParameters = schedulerType == SchedulerType.QUARTZ
                ? "no arguments or a single org.quartz.JobExecutionContext argument"
                : "no arguments";
            throw new ProcessingErrorException("""
                Invalid scheduled method '%s#%s'.

                A scheduled method must be non-private and have %s, because the generated job calls it.

                Fix: make the method non-private and change its arguments accordingly.
                """.formatted(type.getQualifiedName(), method, allowedParameters).trim(), method);
        }
    }

    private boolean hasCallableParameters(ExecutableElement method, SchedulerType schedulerType) {
        var parameters = method.getParameters();
        var requiredParameters = method.isVarArgs() ? parameters.size() - 1 : parameters.size();
        if (parameters.isEmpty() || schedulerType != SchedulerType.QUARTZ) {
            return requiredParameters == 0;
        }
        var firstType = parameters.getFirst().asType();
        var contextType = requiredParameters == 0 ? ((ArrayType) firstType).getComponentType() : firstType;
        return requiredParameters <= 1
            && this.types.isAssignable(this.elements.getTypeElement("org.quartz.JobExecutionContext").asType(), this.types.erasure(contextType));
    }

    private SchedulingTrigger parseSchedulerType(Element method) {
        for (var entry : SchedulingAnnotationProcessor.TRIGGER_TYPES.entrySet()) {
            var schedulerType = entry.getKey();
            for (var annotationType : entry.getValue()) {
                var annotation = AnnotationUtils.findAnnotation(this.elements, method, annotationType);
                if (annotation != null) {
                    return new SchedulingTrigger(schedulerType, annotation);
                }
            }
        }
        throw new IllegalStateException("""
            Kora internal error: scheduled method '%s' was selected for generation, but no supported scheduling annotation was found.

            Supported annotations: %s.
            """.formatted(method, SchedulingAnnotationProcessor.TRIGGERS).trim());
    }
}
