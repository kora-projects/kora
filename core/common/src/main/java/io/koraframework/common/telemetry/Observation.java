package io.koraframework.common.telemetry;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Context;

public interface Observation {
    ScopedValue<Observation> VALUE = ScopedValue.newInstance();

    Span span();

    static <T extends Observation> T current(Class<T> clazz) {
        return clazz.cast(VALUE.get());
    }

    void end();

    void observeError(Throwable e);

    static ScopedValue.Carrier scoped(Observation observation) {
        return scoped(observation, observation.span().getSpanContext().isValid() ? Context.current().with(observation.span()) : Context.current());
    }

    static ScopedValue.Carrier scoped(Observation observation, Context context) {
        return ScopedValue
            .where(Observation.VALUE, observation)
            .where(OpentelemetryContext.VALUE, context);
    }
}
