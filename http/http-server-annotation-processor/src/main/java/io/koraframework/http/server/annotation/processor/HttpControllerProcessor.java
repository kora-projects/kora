package io.koraframework.http.server.annotation.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import io.koraframework.annotation.processor.common.AbstractKoraProcessor;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonUtils;

import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.koraframework.http.server.annotation.processor.HttpServerClassNames.httpController;

public class HttpControllerProcessor extends AbstractKoraProcessor {
    @Override
    public Set<ClassName> getSupportedAnnotationClassNames() {
        return Set.of(httpController);
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
    }

    @Override
    public void process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv, Map<ClassName, List<AnnotatedElement>> annotatedElements) {
        for (var controller : annotatedElements.getOrDefault(httpController, List.of())) {
            this.processController(controller.element(), roundEnv);
        }
    }

    private void processController(Element controller, RoundEnvironment roundEnv) {
        var methodGenerator = new RequestHandlerGenerator(this.processingEnv);
        var generator = new ControllerModuleGenerator(this.types, this.elements, roundEnv, methodGenerator);
        JavaFile file;
        try {
            var annotation = AnnotationUtils.findAnnotation(controller, httpController);
            if ("".equals(AnnotationUtils.parseAnnotationValueWithoutDefault(annotation, "value"))) {
                throw new HttpProcessorException("""
                Explicit empty controller prefix is not allowed.

                Fix:
                  Use @HttpController without an argument for routes with no common prefix, or specify the desired path prefix, for example @HttpController("/api").
                """, controller);
            }
            file = generator.generateController((TypeElement) controller);
        } catch (HttpProcessorException e) {
            e.printError(this.processingEnv);
            return;
        }
        if (file != null) {
            CommonUtils.safeWriteTo(this.processingEnv, file);
        }
    }
}
