package io.koraframework.test.extension.junit5;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.internal.creation.MockSettingsImpl;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

record GraphMockitoContext(Map<Object, MockSettingsImpl<?>> mocksMap,
                           Set<Object> spySet) {

    private static final ExtensionContext.Namespace MOCKITO = ExtensionContext.Namespace.create("org.mockito.kora");

    GraphMockitoContext() {
        this(new HashMap<>(), new HashSet<>());
    }

    public boolean isEmpty() {
        return mocksMap.isEmpty() && spySet.isEmpty();
    }

    static GraphMockitoContext get(ExtensionContext context) {
        return context.getStore(MOCKITO).computeIfAbsent(GraphMockitoContext.class, (k) -> new GraphMockitoContext(), GraphMockitoContext.class);
    }

    @Nullable
    static GraphMockitoContext remove(ExtensionContext context) {
        var mockitoContext = context.getStore(MOCKITO).get(GraphMockitoContext.class, GraphMockitoContext.class);
        if (mockitoContext != null) {
            context.getStore(MOCKITO).remove(GraphMockitoContext.class, GraphMockitoContext.class);
        }
        return mockitoContext;
    }
}
