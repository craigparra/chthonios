package org.chthonios.iac.model.core;

/**
 * Tracks repeated occurrences of a recurring {@link Event}, recording the total count and the
 * timestamp of the most recent observation.
 *
 * @since 1.0.0
 */
public class EventSeries {

    /** The total number of times this event has been observed. */
    private long count;
    /** Epoch milliseconds of the last observed occurrence. */
    private long lastObservedTime;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public EventSeries(){
    }

    /**
     * Constructs an {@code EventSeries} with an initial count and last-observed timestamp.
     *
     * @param count            the initial observation count
     * @param lastObservedTime epoch milliseconds of the last observation
     */
    public EventSeries(long count, long lastObservedTime) {
        this.count = count;
        this.lastObservedTime = lastObservedTime;
    }

    /**
     * Returns the total observation count.
     *
     * @return the observation count
     */
    public long getCount() {
        return count;
    }

    /**
     * Sets the total observation count.
     *
     * @param count the observation count to set
     */
    public void setCount(long count) {
        this.count = count;
    }

    /**
     * Returns the epoch milliseconds of the last observed occurrence.
     *
     * @return the last-observed timestamp
     */
    public long getLastObservedTime() {
        return lastObservedTime;
    }

    /**
     * Sets the epoch milliseconds of the last observed occurrence.
     *
     * @param lastObservedTime the timestamp to set
     */
    public void setLastObservedTime(long lastObservedTime) {
        this.lastObservedTime = lastObservedTime;
    }

    @Override
    public String toString() {
        return "EventSeries{" +
                "count=" + count +
                ", lastObservedTime=" + lastObservedTime +
                '}';
    }
}
