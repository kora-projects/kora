package io.koraframework.scheduling.common;

import io.koraframework.common.telemetry.Observation;
import io.koraframework.common.telemetry.OpentelemetryContext;
import io.koraframework.logging.common.MDC;
import io.koraframework.scheduling.common.telemetry.SchedulingObservation;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;
import io.opentelemetry.context.Context;

import java.util.function.Consumer;

public final class SchedulingJobRunner {

    private SchedulingJobRunner() { }

    public static void run(SchedulingTelemetry telemetry, Runnable job) {
        runInScope(telemetry, observation -> {
            try {
                job.run();
            } catch (Throwable e) {
                observation.observeError(e);
                throw e;
            }
        });
    }

    public static void run(SchedulingTelemetry telemetry, Runnable job, Consumer<Throwable> onError) {
        runInScope(telemetry, observation -> {
            try {
                job.run();
            } catch (Throwable e) {
                observation.observeError(e);
                onError.accept(e);
            }
        });
    }

    private static void runInScope(SchedulingTelemetry telemetry, Consumer<SchedulingObservation> job) {
        ScopedValue.where(MDC.VALUE, new MDC())
            .where(OpentelemetryContext.VALUE, Context.root())
            .run(() -> {
                org.slf4j.MDC.clear();
                var observation = telemetry.observe();
                Observation.scoped(observation, Context.root().with(observation.span()))
                    .run(() -> {
                        observation.observeRun();
                        try {
                            job.accept(observation);
                        } finally {
                            observation.end();
                        }
                    });
            });
    }
}
