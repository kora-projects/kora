package io.koraframework.test.extension.junit5;

import io.koraframework.application.graph.ApplicationGraphDraw;
import io.koraframework.application.graph.Graph;
import io.koraframework.application.graph.InitializedGraph;
import io.koraframework.application.graph.Node;
import io.koraframework.application.graph.RefreshableGraph;
import io.koraframework.application.graph.Wrapped;
import io.koraframework.application.graph.internal.GraphImpl;
import org.junit.jupiter.api.extension.ExtensionConfigurationException;

import java.lang.reflect.Type;
import java.util.Set;
import java.util.stream.Collectors;

record TestGraphContext(InitializedGraph initializedGraph,
                        ApplicationGraphDraw graphDraw,
                        KoraAppGraph koraAppGraph) {

    Object getComponent(GraphCandidate candidate, String injectionPoint) {
        if (KoraAppGraph.class.equals(candidate.type())) {
            return koraAppGraph;
        }

        if (Graph.class.equals(candidate.type())
            || GraphImpl.class.equals(candidate.type())
            || RefreshableGraph.class.equals(candidate.type())) {
            return initializedGraph;
        }

        Set<Node<?>> nodes = GraphUtils.findNodeByTypeOrAssignable(graphDraw, candidate);
        if (nodes.size() == 1) {
            Node<?> node = nodes.iterator().next();
            var object = initializedGraph.get(node);
            boolean isNodeWrapped = GraphUtils.isWrapped(node.type());
            boolean isCandidateWrapped = GraphUtils.isWrapped(candidate.type());
            // a component can wrap a value and implement the requested contract itself, the way JdbcDataSource and
            // CassandraSession do, and then the component is what was asked for, not the value it wraps
            if (isNodeWrapped && !isCandidateWrapped && object instanceof Wrapped<?> w && !isInstanceOfCandidate(object, candidate.type())) {
                return w.value();
            } else {
                return object;
            }
        }
        if (nodes.size() > 1) {
            var matches = nodes.stream()
                .map(node -> "  - " + node)
                .sorted()
                .collect(Collectors.joining("\n"));
            throw new ExtensionConfigurationException("""
                Cannot inject Kora component:
                  %s

                Injection point:
                  %s

                Problem:
                  Expected one matching graph component, but found %d:
                %s

                Fix:
                  Add or correct @Tag to select one component.
                """.formatted(candidate, injectionPoint, nodes.size(), matches));
        }

        throw new ExtensionConfigurationException("""
            Cannot inject Kora component:
              %s

            Injection point:
              %s

            Problem:
              No matching component was found in the application graph.

            Check:
              - the component exists in the application graph;
              - @Tag matches the graph component;
              - @KoraAppTest components/modules include the required graph root.
            """.formatted(candidate, injectionPoint));
    }

    private static boolean isInstanceOfCandidate(Object object, Type candidateType) {
        var candidateFlat = GraphUtils.getTypeFlat(candidateType);
        return !candidateFlat.isEmpty() && candidateFlat.get(0).isInstance(object);
    }
}
