package io.koraframework.database.processor.common;

import org.jspecify.annotations.Nullable;

public final class QueryParameterException extends RuntimeException {

    @Nullable
    private final Integer parameterIndex;

    QueryParameterException(String message, @Nullable Integer parameterIndex) {
        super(message);
        this.parameterIndex = parameterIndex;
    }

    @Nullable
    public Integer parameterIndex() {
        return parameterIndex;
    }
}
