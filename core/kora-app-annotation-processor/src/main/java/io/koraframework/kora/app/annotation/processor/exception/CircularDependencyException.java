package io.koraframework.kora.app.annotation.processor.exception;

import com.palantir.javapoet.TypeName;
import io.koraframework.annotation.processor.common.CommonClassNames;
import io.koraframework.annotation.processor.common.ProcessingError;
import io.koraframework.annotation.processor.common.ProcessingErrorException;
import io.koraframework.kora.app.annotation.processor.component.DependencyClaim;
import io.koraframework.kora.app.annotation.processor.declaration.ComponentDeclaration;
import org.jspecify.annotations.Nullable;

import javax.lang.model.util.Elements;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public class CircularDependencyException extends ProcessingErrorException {
    private static final String LAZY_ACCESS_FIX = "Break the cycle with ValueOf<T> or PromiseOf<T> where lazy access is valid.";

    /**
     * @param cycle     components forming the cycle, the last one is the component that closes the cycle
     * @param requester component whose dependency closes the cycle
     * @param claim     dependency of the requester that closes the cycle
     * @param note      why the cycle cannot be broken automatically
     * @param fix       fix specific to the reason from note
     */
    public CircularDependencyException(Elements elements,
                                       List<ComponentDeclaration> cycle,
                                       ComponentDeclaration declaration,
                                       ComponentDeclaration requester,
                                       DependencyClaim claim,
                                       @Nullable String note,
                                       @Nullable String fix) {
        this(getError(elements, cycle, declaration, requester, claim, note, Stream.concat(Stream.ofNullable(fix), Stream.of(LAZY_ACCESS_FIX)).toList()));
    }

    private CircularDependencyException(ProcessingError error) {
        super(error);
    }

    /**
     * A cycle that exists only because an item of {@code All<T>} uses the component that requests the collection
     *
     * @param cycle components forming the cycle from the item to the component that requests the collection, the last one is the item again
     * @param claim collection that closes the cycle
     */
    public static CircularDependencyException ofCollectionItem(Elements elements, List<ComponentDeclaration> cycle, DependencyClaim claim) {
        var item = cycle.getFirst();
        var requester = cycle.get(cycle.size() - 2);
        var fixes = new ArrayList<String>();
        final String note;
        if (item == requester) {
            note = "This component is an item of the collection that it requests.";
            fixes.add("Request All<PromiseOf<T>> instead, only this collection may contain the component that requests it.");
        } else {
            note = "All<T> contains every matching component of the graph, and this component is in the graph because another component requests it directly.\n  ValueOf<T> and PromiseOf<T> do not break this cycle.";
        }
        if (claim.tag() == null) {
            fixes.add("Add a @Tag to this component and request it by the tag, then All<T> without a tag does not contain it.");
        }
        return new CircularDependencyException(getError(elements, cycle, item, requester, claim, note, fixes));
    }

    private static ProcessingError getError(Elements elements,
                                            List<ComponentDeclaration> cycle,
                                            ComponentDeclaration declaration,
                                            ComponentDeclaration requester,
                                            DependencyClaim claim,
                                            @Nullable String note,
                                            List<String> fixes) {
        var msg = new StringBuilder();
        msg.append("Circular dependency found:\n  ").append(TypeName.get(declaration.type()));
        msg.append(DependencySourceFormatter.tagSuffix(elements, declaration.tag()));
        msg.append("\n\nDependency cycle:");
        for (int i = 0; i < cycle.size(); i++) {
            msg.append(i == 0 ? "\n  @--- " : "\n  ^--- ").append(cycle.get(i).declarationString());
        }
        msg.append(" [CYCLE]");
        msg.append(DependencySourceFormatter.requiredAtSection(requester, claim.source()));
        if (note != null) {
            msg.append("\n\nNote:\n  ").append(note);
        }
        msg.append("\n\nFix:");
        for (var fix : fixes) {
            msg.append("\n  - ").append(fix);
        }
        msg.append("\n  - Move shared state into a separate component.");
        msg.append("\n  - Do not create dependency cycles in ").append(CommonClassNames.lifecycle.simpleName()).append('.');
        return new ProcessingError(msg.toString(), claim.source() == null ? declaration.source() : claim.source());
    }
}
