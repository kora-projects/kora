package io.koraframework.kora.app.ksp.exception

import com.google.devtools.ksp.processing.Resolver
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.kora.app.ksp.component.DependencyClaim
import io.koraframework.kora.app.ksp.declaration.ComponentDeclaration
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.exception.ProcessingError
import io.koraframework.ksp.common.exception.ProcessingErrorException

/**
 * @param cycle     components forming the cycle, the last one is the component that closes the cycle
 * @param requester component whose dependency closes the cycle
 * @param claim     dependency of the requester that closes the cycle
 * @param note      why the cycle cannot be broken automatically
 * @param fixes     what can be done about this cycle
 */
class CircularDependencyException private constructor(
    resolver: Resolver,
    val cycle: List<ComponentDeclaration>,
    val declaration: ComponentDeclaration,
    val requester: ComponentDeclaration,
    val claim: DependencyClaim,
    val note: String?,
    val fixes: List<String>
) : ProcessingErrorException(
    getError(resolver, cycle, declaration, requester, claim, note, fixes)
) {

    /**
     * @param fix fix specific to the reason from note
     */
    constructor(
        resolver: Resolver,
        cycle: List<ComponentDeclaration>,
        declaration: ComponentDeclaration,
        requester: ComponentDeclaration,
        claim: DependencyClaim,
        note: String?,
        fix: String?
    ) : this(resolver, cycle, declaration, requester, claim, note, listOfNotNull(fix, LAZY_ACCESS_FIX))

    companion object {
        private const val LAZY_ACCESS_FIX = "Break the cycle with ValueOf<T> or PromiseOf<T> where lazy access is valid."

        /**
         * A cycle that exists only because an item of `All<T>` uses the component that requests the collection
         *
         * @param cycle components forming the cycle from the item to the component that requests the collection, the last one is the item again
         * @param claim collection that closes the cycle
         */
        fun ofCollectionItem(resolver: Resolver, cycle: List<ComponentDeclaration>, claim: DependencyClaim): CircularDependencyException {
            val item = cycle.first()
            val requester = cycle[cycle.size - 2]
            val fixes = mutableListOf<String>()
            val note: String
            if (item === requester) {
                note = "This component is an item of the collection that it requests."
                fixes.add("Request All<PromiseOf<T>> instead, only this collection may contain the component that requests it.")
            } else {
                note = "All<T> contains every matching component of the graph, and this component is in the graph because another component requests it directly.\n  ValueOf<T> and PromiseOf<T> do not break this cycle."
            }
            if (claim.tag == null) {
                fixes.add("Add a @Tag to this component and request it by the tag, then All<T> without a tag does not contain it.")
            }
            return CircularDependencyException(resolver, cycle, item, requester, claim, note, fixes)
        }

        private fun getError(
            resolver: Resolver,
            cycle: List<ComponentDeclaration>,
            declaration: ComponentDeclaration,
            requester: ComponentDeclaration,
            claim: DependencyClaim,
            note: String?,
            fixes: List<String>
        ): ProcessingError {
            val msg = StringBuilder()
            msg.append("Circular dependency found:\n  ").append(declaration.type.toTypeName())
            msg.append(DependencySourceFormatter.tagSuffix(resolver, declaration.tag))
            msg.append("\n\nDependency cycle:")
            cycle.forEachIndexed { i, component ->
                msg.append(if (i == 0) "\n  @--- " else "\n  ^--- ").append(component.declarationString())
            }
            msg.append(" [CYCLE]")
            msg.append(DependencySourceFormatter.requiredAtSection(requester, claim.source))
            if (note != null) {
                msg.append("\n\nNote:\n  ").append(note)
            }
            msg.append("\n\nFix:")
            for (fix in fixes) {
                msg.append("\n  - ").append(fix)
            }
            msg.append("\n  - Move shared state into a separate component.")
            msg.append("\n  - Do not create dependency cycles in ${CommonClassNames.lifecycle.simpleName}.")
            return ProcessingError(msg.toString(), claim.source ?: declaration.source)
        }
    }
}
