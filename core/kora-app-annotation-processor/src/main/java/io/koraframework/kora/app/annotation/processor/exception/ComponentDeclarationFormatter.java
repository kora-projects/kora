package io.koraframework.kora.app.annotation.processor.exception;

import io.koraframework.kora.app.annotation.processor.common.DependencySourceFormatter;
import io.koraframework.kora.app.annotation.processor.declaration.ComponentDeclaration;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;

public final class ComponentDeclarationFormatter {

    private ComponentDeclarationFormatter() {}

    /**
     * "Required at" section for a dependency claim of the component: its signature and the requested parameter.
     * Starts with blank line so it can be appended right after the previous section.
     */
    public static String requiredAtSection(ComponentDeclaration declaration, @Nullable Element claimSource) {
        var msg = "\n\nRequired at:\n  " + requiredAt(declaration, claimSource);
        if (claimSource instanceof VariableElement parameter) {
            msg += "\n  parameter: " + DependencySourceFormatter.parameter(parameter);
        }
        return msg;
    }

    private static String requiredAt(ComponentDeclaration declaration, @Nullable Element claimSource) {
        var executable = findExecutable(claimSource);
        if (executable == null) {
            executable = findExecutable(declaration.source());
        }
        if (executable == null || !(executable.getEnclosingElement() instanceof TypeElement)) {
            return declaration.declarationString();
        }
        return DependencySourceFormatter.signature(executable, claimSource);
    }

    @Nullable
    private static ExecutableElement findExecutable(@Nullable Element element) {
        while (element != null) {
            if (element instanceof ExecutableElement executable) {
                return executable;
            }
            if (element instanceof TypeElement) {
                return null;
            }
            element = element.getEnclosingElement();
        }
        return null;
    }
}
