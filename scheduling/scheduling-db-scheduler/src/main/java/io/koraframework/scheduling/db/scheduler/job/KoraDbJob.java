package io.koraframework.scheduling.db.scheduler.job;

import com.github.kagkarlsson.scheduler.task.Task;
import io.koraframework.scheduling.common.SchedulingJobRunner;
import io.koraframework.scheduling.common.telemetry.SchedulingTelemetry;

import java.util.Objects;

public abstract class KoraDbJob implements DbSchedulerJob {

    protected final SchedulingTelemetry telemetry;
    protected final Runnable command;
    protected final String name;

    protected KoraDbJob(SchedulingTelemetry telemetry, Runnable command, String name) {
        this.telemetry = Objects.requireNonNull(telemetry);
        this.command = Objects.requireNonNull(command);
        this.name = Objects.requireNonNull(name);
    }

    @Override
    public abstract Task<?> task();

    protected final void runJob() {
        SchedulingJobRunner.run(this.telemetry, this.command);
    }

    @Override
    public String toString() {
        return "'%s#%s'".formatted(this.telemetry.jobClass().getCanonicalName(), this.telemetry.jobMethod());
    }
}
