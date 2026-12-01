package org.chthonios.iac.model.core;

/**
 * Spec for a {@link ResourceLogPolicy}, defining the event log retention policy in terms of a
 * maximum duration and/or a maximum entry count.
 *
 * @since 1.0.0
 */
public class ResourceLogPolicySpec {

    /** ISO 8601 duration string for log retention (e.g. {@code P30D}); {@code null} means no time limit. */
    private String duration = null;
    /** Maximum number of log entries to retain; {@code null} means no count limit. */
    private Long count = null;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceLogPolicySpec() {
    }

    /**
     * Constructs a {@code ResourceLogPolicySpec} with both a retention duration and count.
     *
     * @param duration the ISO 8601 retention duration, or {@code null} for no time limit
     * @param count    the maximum entry count, or {@code null} for no count limit
     */
    public ResourceLogPolicySpec(String duration, Long count) {
        this.duration = duration;
        this.count = count;
    }

    /**
     * Returns the maximum number of log entries to retain.
     *
     * @return the count, or {@code null} if unlimited
     */
    public Long getCount() {
        return count;
    }

    /**
     * Sets the maximum number of log entries to retain.
     *
     * @param count the count to set, or {@code null} for unlimited
     */
    public void setCount(Long count) {
        this.count = count;
    }

    /**
     * Returns the ISO 8601 log retention duration.
     *
     * @return the duration string, or {@code null} if unlimited
     */
    public String getDuration() {
        return duration;
    }

    /**
     * Sets the ISO 8601 log retention duration.
     *
     * @param duration the duration string to set, or {@code null} for unlimited
     */
    public void setDuration(String duration) {
        this.duration = duration;
    }

    @Override
    public String toString() {
        return "ResourceLogPolicySpec{" +
                "duration=" + duration +
                ", count=" + count +
                '}';
    }
}
