package io.koraframework.logging.annotation.processor.aop;

import com.palantir.javapoet.ClassName;
import org.jspecify.annotations.Nullable;
import io.koraframework.annotation.processor.common.AnnotationUtils;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import java.util.List;
import java.util.Optional;

import static io.koraframework.logging.annotation.processor.aop.LogAspectClassNames.*;

public class LogAspectUtils {
    public static final List<String> LEVELS = List.of("ERROR", "WARN", "INFO", "DEBUG", "TRACE");

    @Nullable
    public static String logInLevel(ExecutableElement method, ProcessingEnvironment env) {
        return messageLevel(method, logIn, env);
    }

    @Nullable
    public static String logOutLevel(ExecutableElement method, ProcessingEnvironment env) {
        return messageLevel(method, logOut, env);
    }

    @Nullable
    private static String messageLevel(ExecutableElement method, ClassName messageAnnotationName, ProcessingEnvironment env) {
        var logAnnotation = AnnotationUtils.findAnnotation(method, log);
        var messageAnnotation = AnnotationUtils.findAnnotation(method, messageAnnotationName);
        if (logAnnotation == null && messageAnnotation == null) {
            return null;
        }
        if (messageAnnotation != null) {
            var level = parseLogLevel(messageAnnotation, env);
            if (level != null) {
                return level;
            }
        }
        if (logAnnotation != null) {
            var level = parseLogLevel(logAnnotation, env);
            if (level != null) {
                return level;
            }
        }
        return "INFO";
    }

    @Nullable
    public static String logResultLevel(ExecutableElement method, String logOutLevel, ProcessingEnvironment env) {
        return valueLevel(method, logResult, logOutLevel, env);
    }

    @Nullable
    public static String logParameterLevel(VariableElement parameter, String logInLevel, ProcessingEnvironment env) {
        return valueLevel(parameter, log, logInLevel, env);
    }

    @Nullable
    private static String valueLevel(Element element, ClassName levelAnnotationName, String messageLevel, ProcessingEnvironment env) {
        var logOffAnnotation = AnnotationUtils.findAnnotation(element, logOff);
        if (logOffAnnotation != null) {
            return null;
        }
        var level = parseLogLevel(AnnotationUtils.findAnnotation(element, levelAnnotationName), env);
        if (level == null) {
            level = "DEBUG";
        }
        return LEVELS.indexOf(messageLevel) > LEVELS.indexOf(level) ? messageLevel : level;
    }

    private static String parseLogLevel(AnnotationMirror annotation, ProcessingEnvironment env) {
        return Optional.ofNullable(annotation)
            .flatMap(annotationMirror -> env.getElementUtils().getElementValuesWithDefaults(annotationMirror)
                .entrySet()
                .stream()
                .filter(entry -> entry.getKey().getSimpleName().toString().equals("value"))
                .map(entry -> entry.getValue().getValue().toString())
                .findFirst()
            ).orElse(null);
    }
}
