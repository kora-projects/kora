package io.koraframework.application.graph;

import org.jspecify.annotations.Nullable;

abstract class BasePromiseOf<T> implements PromiseOf<T> {
    @Nullable
    public volatile Graph graph;
}
