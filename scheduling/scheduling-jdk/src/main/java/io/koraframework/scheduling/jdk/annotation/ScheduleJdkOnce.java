package io.koraframework.scheduling.jdk.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.temporal.ChronoUnit;

/**
 * An annotation for scheduling single task with fixed delay before each task.
 *
 * <p>A job declared with {@code config} can be disabled by the {@code enabled} key of its configuration,
 * for example {@code jobs.my-job.enabled = false}, see
 * {@link io.koraframework.scheduling.common.SchedulingJobConfig#enabled()}.
 *
 * <p>When the configuration is changed by a graph refresh, an execution that has not started yet is planned again
 * with the changed settings. A job that has already been executed is not executed again.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
public @interface ScheduleJdkOnce {

    /**
     * @return time in {@link #unit()} that have to elapse before single task will be scheduled
     */
    long delay() default 0;

    /**
     * @return unit to use for {@link #delay()} interpretation
     */
    ChronoUnit unit() default ChronoUnit.MILLIS;

    /**
     * @return path for configuration to apply options (config > annotation options in priority)
     */
    String config() default "";
}
