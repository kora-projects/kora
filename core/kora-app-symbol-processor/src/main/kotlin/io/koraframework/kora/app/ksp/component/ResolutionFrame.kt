package io.koraframework.kora.app.ksp.component

import io.koraframework.kora.app.ksp.declaration.ComponentDeclaration

sealed interface ResolutionFrame {
    data class Root(val declaration: ComponentDeclaration, val declIdx: Int) : ResolutionFrame
    data class Component(
        val declaration: ComponentDeclaration,
        val declIdx: Int,
        val dependenciesToFind: List<DependencyClaim> = ComponentDependencyHelper.parseDependencyClaim(declaration),
        val resolvedDependencies: MutableList<ComponentDependency> = ArrayList(dependenciesToFind.size),
        val currentDependency: Int = 0
    ) : ResolutionFrame
}
