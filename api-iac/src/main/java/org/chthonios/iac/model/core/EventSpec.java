package org.chthonios.iac.model.core;

/**
 * Spec for an {@link Event} resource, carrying the event type, reason, human-readable note,
 * epoch timestamp, action identifier, optional context payload, series tracking data, and
 * reporter identifier.
 *
 * @since 1.0.0
 */
public class EventSpec {

    /** The event severity type. */
    private EventType type;
    /** A short machine-readable reason string. */
    private String reason;
    /** A human-readable description of the event. */
    private String note;
    /** Epoch milliseconds when this event was recorded. */
    private long time;
    /** The action that triggered this event (e.g. the verb). */
    private String action;
    /** Optional arbitrary context payload providing additional event data. */
    private Object context;
    /** Series tracking data for repeated occurrences of this event. */
    private EventSeries series;
    /** Identifier of the component that reported this event. */
    private String reporter;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public EventSpec() {
    }

    /**
     * Constructs an {@code EventSpec} with the given type; records the current time automatically.
     *
     * @param type the event type
     */
    public EventSpec(EventType type) {
        this.type = type;
        this.time = System.currentTimeMillis();
    }

    /**
     * Constructs an {@code EventSpec} with a type and reason; records the current time automatically.
     * The note is initialised to the reason value.
     *
     * @param type   the event type
     * @param reason the event reason
     */
    public EventSpec(EventType type, String reason) {
        this.type = type;
        this.reason = reason;
        this.note = reason;
        this.time = System.currentTimeMillis();
    }

    /**
     * Constructs an {@code EventSpec} with type, reason, note, and explicit timestamp.
     *
     * @param type   the event type
     * @param reason the event reason
     * @param note   the human-readable event note
     * @param time   epoch milliseconds of the event
     */
    public EventSpec(EventType type, String reason, String note, long time) {
        this.type = type;
        this.reason = reason;
        this.note = note;
        this.time = time;
    }

    /**
     * Constructs a fully-specified {@code EventSpec}.
     *
     * @param type     the event type
     * @param reason   the event reason
     * @param note     the human-readable event note
     * @param time     epoch milliseconds of the event
     * @param action   the action that triggered this event
     * @param context  optional context payload
     * @param series   optional series tracking data
     * @param reporter the reporting component identifier
     */
    public EventSpec(EventType type, String reason, String note, long time, String action, Object context, EventSeries series, String reporter) {
        this.type = type;
        this.reason = reason;
        this.note = note;
        this.time = time;
        this.action = action;
        this.context = context;
        this.series = series;
        this.reporter = reporter;
    }

    /**
     * Returns the event type.
     *
     * @return the {@link EventType} value
     */
    public EventType getType() {
        return type;
    }

    /**
     * Sets the event type.
     *
     * @param type the {@link EventType} to set
     */
    public void setType(EventType type) {
        this.type = type;
    }

    /**
     * Returns the machine-readable reason string.
     *
     * @return the reason
     */
    public String getReason() {
        return reason;
    }

    /**
     * Sets the machine-readable reason string.
     *
     * @param reason the reason to set
     */
    public void setReason(String reason) {
        this.reason = reason;
    }

    /**
     * Returns the human-readable event note.
     *
     * @return the note string
     */
    public String getNote() {
        return note;
    }

    /**
     * Sets the human-readable event note.
     *
     * @param note the note string to set
     */
    public void setNote(String note) {
        this.note = note;
    }

    /**
     * Returns the epoch milliseconds when this event was recorded.
     *
     * @return the event timestamp
     */
    public long getTime() {
        return time;
    }

    /**
     * Sets the epoch milliseconds when this event was recorded.
     *
     * @param time the timestamp to set
     */
    public void setTime(long time) {
        this.time = time;
    }

    /**
     * Returns the action identifier that triggered this event.
     *
     * @return the action string, or {@code null} if not set
     */
    public String getAction() {
        return action;
    }

    /**
     * Sets the action identifier that triggered this event.
     *
     * @param action the action string to set
     */
    public void setAction(String action) {
        this.action = action;
    }

    /**
     * Returns the optional context payload.
     *
     * @return the context object, or {@code null} if not set
     */
    public Object getContext() {
        return context;
    }

    /**
     * Sets the optional context payload.
     *
     * @param context the context object to set
     */
    public void setContext(Object context) {
        this.context = context;
    }

    /**
     * Returns the event series tracking data.
     *
     * @return the {@link EventSeries} instance, or {@code null} if not set
     */
    public EventSeries getSeries() {
        return series;
    }

    /**
     * Sets the event series tracking data.
     *
     * @param series the {@link EventSeries} to set
     */
    public void setSeries(EventSeries series) {
        this.series = series;
    }

    /**
     * Returns the reporting component identifier.
     *
     * @return the reporter string, or {@code null} if not set
     */
    public String getReporter() {
        return reporter;
    }

    /**
     * Sets the reporting component identifier.
     *
     * @param reporter the reporter string to set
     */
    public void setReporter(String reporter) {
        this.reporter = reporter;
    }

    @Override
    public String toString() {
        return "EventSpec{" +
                "type=" + type +
                ", reason='" + reason + '\'' +
                ", note='" + note + '\'' +
                ", time=" + time +
                ", action='" + action + '\'' +
                ", context=" + context +
                ", series=" + series +
                ", reporter='" + reporter + '\'' +
                '}';
    }
}
