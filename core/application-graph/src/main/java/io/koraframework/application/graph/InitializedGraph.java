package io.koraframework.application.graph;

public interface InitializedGraph extends RefreshableGraph {

    void init() throws Exception;

    /**
     * Ends this graph's lifecycle. Use a new graph for subsequent initialization or refresh.
     */
    void release() throws Exception;
}
