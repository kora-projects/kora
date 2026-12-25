package io.koraframework.kora.app.annotation.processor.component;

import io.koraframework.kora.app.annotation.processor.declaration.ComponentDeclaration;

import java.util.ArrayList;
import java.util.List;

public sealed interface ResolutionFrame {
    record Root(ComponentDeclaration componentDeclaration, int componentDeclarationIdx) implements ResolutionFrame {}

    record Component(ComponentDeclaration declaration, int declarationIdx, List<DependencyClaim> dependenciesToFind, List<ComponentDependency> resolvedDependencies,
                     int currentDependency) implements ResolutionFrame {
        public Component(ComponentDeclaration declaration, int declarationIdx, List<DependencyClaim> dependenciesToFind) {
            this(declaration, declarationIdx, dependenciesToFind, new ArrayList<>(dependenciesToFind.size()), 0);
        }

        public Component withCurrentDependency(int currentDependency) {
            return new Component(declaration, declarationIdx, dependenciesToFind, resolvedDependencies, currentDependency);
        }
    }
}
