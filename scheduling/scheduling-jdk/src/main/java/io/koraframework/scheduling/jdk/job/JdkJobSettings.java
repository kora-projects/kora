package io.koraframework.scheduling.jdk.job;

import java.time.Duration;

/**
 * Settings of a JDK job that a graph refresh can change without recreating the job.
 *
 * <p>Implementations validate their values on creation: invalid settings fail the refresh and the job keeps its schedule.
 */
interface JdkJobSettings {

    /**
     * @return {@code false} when the job is disabled by the {@code enabled} key of its configuration
     */
    boolean enabled();

    static void requirePositive(String jobName, String property, Duration value) {
        if (value.toMillis() <= 0) {
            throw new IllegalArgumentException("JDK job '%s' property '%s' must be at least 1ms, but was %s".formatted(jobName, property, value));
        }
    }
}
