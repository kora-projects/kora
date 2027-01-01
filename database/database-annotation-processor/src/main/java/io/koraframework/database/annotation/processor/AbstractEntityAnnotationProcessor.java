package io.koraframework.database.annotation.processor;

import com.palantir.javapoet.ClassName;
import io.koraframework.annotation.processor.common.AbstractKoraProcessor;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.database.annotation.processor.entity.DbEntity;

import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

public abstract class AbstractEntityAnnotationProcessor extends AbstractKoraProcessor {

    protected abstract ClassName entityAnnotation();

    protected abstract String databaseName();

    protected abstract void generateMappers(DbEntity entity) throws IOException;

    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return Set.of(this.entityAnnotation());
    }

    @Override
    public void process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv, Map<ClassName, List<AnnotatedElement>> annotatedElements) {
        for (var annotatedList : annotatedElements.values()) {
            for (var annotated : annotatedList) {
                var element = annotated.element();
                if (element.getKind() != ElementKind.RECORD && element.getKind() != ElementKind.CLASS) {
                    var annotation = "@" + this.entityAnnotation().simpleName();
                    this.processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, """
                        %s entity type is invalid:
                          %s

                        Problem:
                          %s can be used only on records and Java bean-like classes.

                        Hint:
                          Kora needs fields or record components to generate %s mappers.

                        Fix:
                          Move %s to a record/class entity type, or remove the annotation.
                        """.formatted(this.databaseName(), element, annotation, this.databaseName(), annotation), element);
                    continue;
                }
                try {
                    var entity = DbEntity.parseEntity(this.types, element.asType());
                    if (entity == null) {
                        this.processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "Can't parse entity from type: " + element, element);
                        continue;
                    }

                    this.generateMappers(entity);
                } catch (ProcessingErrorException e) {
                    e.printError(processingEnv);
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IllegalStateException("Kora internal error: failed to generate " + this.databaseName() + " entity mappers for " + element, e);
                }
            }
        }
    }
}
