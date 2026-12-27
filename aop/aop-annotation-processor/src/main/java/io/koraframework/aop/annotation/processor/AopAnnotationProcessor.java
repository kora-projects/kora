package io.koraframework.aop.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import io.koraframework.annotation.processor.common.*;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

public class AopAnnotationProcessor extends AbstractKoraProcessor {
    private static final Logger log = LoggerFactory.getLogger(AopAnnotationProcessor.class);
    private List<KoraAspect> aspects;
    private Set<ClassName> annotations;
    private AopProcessor aopProcessor;
    private final Map<Element, TypeElement> pendingAbstractAspects = new LinkedHashMap<>();

    public AopAnnotationProcessor() {
    }

    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return this.annotations;
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.aspects = ServiceLoader.load(KoraAspectFactory.class, this.getClass().getClassLoader()).stream()
            .map(ServiceLoader.Provider::get)
            .<KoraAspect>mapMulti((factory, sink) -> factory.create(processingEnv).ifPresent(sink))
            .toList();
        this.aopProcessor = new AopProcessor(this.types, this.elements, this.aspects);
        this.annotations = this.aspects.stream()
            .flatMap(a -> a.getSupportedAnnotationClassNames().stream())
            .collect(Collectors.toSet());

        if (log.isDebugEnabled()) {
            var aspects = this.aspects.stream()
                .map(Object::getClass)
                .map(Class::getCanonicalName)
                .collect(Collectors.joining("\n\t", "\t", "")).indent(4);
            log.debug("Discovered aspects:\n{}", aspects);
        }

    }

    @Override
    protected void process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv, Map<ClassName, List<AnnotatedElement>> annotatedElements) {
        record RoundAnnotations(List<? extends TypeElement> withAopAnnotation, List<? extends TypeElement> noAopAnnotation) {}

        var roundAnnotations = annotations.stream()
            .filter(a -> this.annotations.contains(ClassName.get(a)))
            .collect(Collectors.teeing(
                Collectors.filtering(a -> AnnotationUtils.isAnnotationPresent(a, CommonClassNames.aopAnnotation), Collectors.toList()),
                Collectors.filtering(a -> !AnnotationUtils.isAnnotationPresent(a, CommonClassNames.aopAnnotation), Collectors.toList()),
                RoundAnnotations::new
            ));
        for (var typeElement : roundAnnotations.noAopAnnotation()) {
            log.warn("Annotation {} has no @AopAnnotation marker, it will not be handled by some util methods", typeElement.getSimpleName());
        }

        var elements = roundEnv.getElementsAnnotatedWithAny(roundAnnotations.withAopAnnotation().toArray(TypeElement[]::new));
        var classesToProcess = new HashMap<ClassName, TypeElement>();

        for (var element : elements) {
            var typeElement = this.findTypeElement(element);
            if (typeElement.isRight()) {
                typeElement.right().print(processingEnv);
            } else if (typeElement.isLeft() && typeElement.left() != null) {
                var te = typeElement.left();
                if (te.getModifiers().contains(Modifier.ABSTRACT)) {
                    this.pendingAbstractAspects.put(element, te);
                } else {
                    classesToProcess.put(ClassName.get(te), te);
                }
            }
        }
        if (roundEnv.processingOver() && !roundEnv.errorRaised()) {
            this.pendingAbstractAspects.forEach((element, owner) ->
                this.messager.printMessage(Diagnostic.Kind.ERROR, abstractClassError(owner), element));
        }

        if (!classesToProcess.isEmpty()) {
            if (log.isInfoEnabled()) {
                LogUtils.logElementsFull(log, Level.INFO, "Components with aspects found", classesToProcess.values());
            }
        }

        for (var te : classesToProcess.values()) {
            TypeSpec typeSpec;
            try {
                typeSpec = this.aopProcessor.applyAspects(te);
            } catch (ProcessingErrorException e) {
                e.printError(this.processingEnv);
                continue;
            }

            var packageElement = this.elements.getPackageOf(te);
            var javaFile = JavaFile.builder(packageElement.getQualifiedName().toString(), typeSpec.toBuilder().addOriginatingElement(te).build()).build();
            try {
                javaFile.writeTo(this.processingEnv.getFiler());
                if (AnnotationUtils.isAnnotationPresent(te, CommonClassNames.koraGenerated)) {
                    this.pendingAbstractAspects.entrySet().removeIf(entry ->
                        this.hasPropagatedAspects(entry.getKey(), entry.getValue(), te));
                }
            } catch (IOException e) {
                throw new IllegalStateException("""
                    Kora internal error: failed to write generated AOP proxy '%s' for '%s'.

                    This is not caused by the annotated class itself. Check that annotation processing can write to the generated sources directory and that no generated file is locked by another process.
                    """.formatted(typeSpec.name(), te.getQualifiedName()).trim(), e);
            }
        }
    }

    private boolean hasPropagatedAspects(Element source, TypeElement owner, TypeElement generated) {
        if (!this.types.isSubtype(this.types.erasure(generated.asType()), this.types.erasure(owner.asType()))) {
            return false;
        }
        if (source.equals(owner)) {
            return this.hasSameAspectAnnotations(source, generated);
        }
        var sourceMethod = source instanceof ExecutableElement method
            ? method
            : (ExecutableElement) source.getEnclosingElement();
        for (var member : generated.getEnclosedElements()) {
            if (member instanceof ExecutableElement method && this.elements.overrides(method, sourceMethod, generated)) {
                if (source.equals(sourceMethod)) {
                    return this.hasSameAspectAnnotations(source, method);
                }
                var parameterIndex = sourceMethod.getParameters().indexOf(source);
                return this.hasSameAspectAnnotations(source, method.getParameters().get(parameterIndex));
            }
        }
        return false;
    }

    private boolean hasSameAspectAnnotations(Element source, Element target) {
        return source.getAnnotationMirrors().stream()
            .map(annotation -> ClassName.get((TypeElement) annotation.getAnnotationType().asElement()))
            .filter(this.annotations::contains)
            .allMatch(annotation -> AnnotationUtils.isAnnotationPresent(target, annotation));
    }

    @Nullable
    private Either<TypeElement, ProcessingError> findTypeElement(Element element) {
        if (element.getKind() == ElementKind.INTERFACE) {
            return Either.left(null);
        }
        if (element.getKind() == ElementKind.CLASS) {
            if (element.getModifiers().contains(Modifier.FINAL)) {
                return Either.right(new ProcessingError(finalClassError((TypeElement) element), element));
            }
            var typeElement = (TypeElement) element;
            if (element.getModifiers().contains(Modifier.ABSTRACT)) {
                return Either.left(typeElement);
            }
            var constructor = AopUtils.findAopConstructor(typeElement);
            if (constructor == null) {
                return Either.right(new ProcessingError(missingConstructorError(typeElement), element));
            }
            return Either.left(typeElement);
        }
        if (element.getKind() == ElementKind.PARAMETER) {
            return this.findTypeElement(element.getEnclosingElement());
        }
        if (element.getKind() != ElementKind.METHOD) {
            return Either.right(new ProcessingError(unsupportedTargetError(element), element));
        }
        if (element.getModifiers().contains(Modifier.FINAL)) {
            return Either.right(new ProcessingError(finalMethodError(element), element));
        }
        if (element.getModifiers().contains(Modifier.PRIVATE)) {
            return Either.right(new ProcessingError(privateMethodError(element), element));
        }
        if (element.getModifiers().contains(Modifier.STATIC)) {
            return Either.right(new ProcessingError(staticMethodError(element), element));
        }
        return this.findTypeElement(element.getEnclosingElement());
    }

    private static String abstractClassError(TypeElement element) {
        return """
            AOP aspect cannot be applied to abstract class '%s'.

            AOP requires a concrete class to proxy. No generated implementation carries this annotation for the indicated target.

            Fix:
              - Move the aspect annotation to a concrete non-final class.
              - For a member aspect, move the annotation to the corresponding non-final override in a concrete class.
            """.formatted(element.getQualifiedName()).trim();
    }

    private static String finalClassError(TypeElement element) {
        return """
            AOP aspect cannot be applied to class '%s' because the class is final.

            Fix: remove the final modifier, or move the aspect annotation to a non-final member method.
            """.formatted(element.getQualifiedName()).trim();
    }

    private static String missingConstructorError(TypeElement element) {
        return """
            AOP proxy cannot be generated for '%s': no suitable constructor was found.

            Fix: provide at least one public or protected or package-private constructor that can be called from the generated proxy.
            """.formatted(element.getQualifiedName()).trim();
    }

    private static String unsupportedTargetError(Element element) {
        return """
            AOP aspect cannot be applied to %s '%s'.

            Fix: apply aspect annotations only to classes, member methods, or method parameters inside a proxied class.
            """.formatted(element.getKind(), element).trim();
    }

    private static String finalMethodError(Element element) {
        return """
            AOP aspect cannot be applied to method '%s#%s()' because the method is final.

            Fix: remove the final modifier, or apply the aspect to a non-final method.
            """.formatted(element.getEnclosingElement().getSimpleName(), element.getSimpleName()).trim();
    }

    private static String privateMethodError(Element element) {
        return """
            AOP aspect cannot be applied to method '%s#%s()' because the method is private.

            Fix: make the method public or protected or package-private so the generated proxy can override it.
            """.formatted(element.getEnclosingElement().getSimpleName(), element.getSimpleName()).trim();
    }

    private static String staticMethodError(Element element) {
        return """
            AOP aspect cannot be applied to method '%s#%s()' because the method is static.

            Fix: make the method an instance method so the generated proxy can override it.
            """.formatted(element.getEnclosingElement().getSimpleName(), element.getSimpleName()).trim();
    }
}
