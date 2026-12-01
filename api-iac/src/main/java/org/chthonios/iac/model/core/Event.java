package org.chthonios.iac.model.core;


import org.apache.commons.lang3.StringUtils;

/**
 * IAC resource representing an event recorded against a resource lifecycle operation. Events carry
 * a type ({@link EventType}), a reason, a human-readable note, an optional context payload, and
 * series information for repeated occurrences. Static factory methods provide convenient
 * construction of {@link EventType#Normal}, {@link EventType#Warning}, and {@link EventType#Error} events.
 *
 * @since 1.0.0
 */
public class Event extends Resource{

    /** Spec describing the event attributes. */
    protected EventSpec spec;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public Event() {
    }

    /**
     * Constructs an {@code Event} with the given metadata and spec.
     *
     * @param metadata the resource metadata
     * @param spec     the event spec
     */
    public Event(ResourceMetadata metadata, EventSpec spec) {
        super("iac.chthonios.org/v1", "Event", metadata);
        this.spec = spec;
    }

    /**
     * Constructs an {@code Event} with a custom API version and kind.
     *
     * @param apiVersion the API version string
     * @param kind       the event kind
     * @param metadata   the resource metadata
     * @param spec       the event spec
     */
    public Event(String apiVersion, String kind, ResourceMetadata metadata, EventSpec spec) {
        super(apiVersion, kind, metadata);
        this.spec = spec;
    }

    /**
     * Sets the event reason, and the note if the note is currently empty.
     *
     * @param reason the reason string
     * @return this event (for chaining)
     */
    public Event withReason (String reason) {
        this.spec.setReason(reason);
        if (StringUtils.isEmpty(this.spec.getNote())) {
            this.spec.setNote(reason);
        }
        return this;
    }

    /**
     * Sets the human-readable note on this event.
     *
     * @param note the note string
     * @return this event (for chaining)
     */
    public Event withNote (String note) {
        this.spec.setNote(note);
        return this;
    }

    /**
     * Sets the reporter identifier on this event.
     *
     * @param reporter the reporter string
     * @return this event (for chaining)
     */
    public Event withReporter (String reporter) {
        this.spec.setReporter(reporter);
        return this;
    }

    /**
     * Sets the arbitrary context payload on this event.
     *
     * @param context the context object
     * @return this event (for chaining)
     */
    public Event withContext (Object context) {
        this.spec.setContext(context);
        return this;
    }

    /**
     * Creates a new {@link EventType#Normal} event with empty metadata.
     *
     * @return a new normal {@code Event}
     */
    public static Event normal () {
        return new Event(
                new ResourceMetadata(),
                new EventSpec(EventType.Normal)
        );
    }

    /**
     * Creates a new {@link EventType#Normal} event with the given reason.
     *
     * @param reason the event reason
     * @return a new normal {@code Event} with the given reason
     */
    public static Event normal (String reason) {
        return new Event(
                new ResourceMetadata(),
                new EventSpec(EventType.Normal, reason)
        );
    }

    /**
     * Creates a new {@link EventType#Warning} event with empty metadata.
     *
     * @return a new warning {@code Event}
     */
    public static Event warning () {
        return new Event(
                new ResourceMetadata(),
                new EventSpec(EventType.Warning)
        );
    }

    /**
     * Creates a new {@link EventType#Warning} event with the given reason.
     *
     * @param reason the event reason
     * @return a new warning {@code Event} with the given reason
     */
    public static Event warning (String reason) {
        return new Event(
                new ResourceMetadata(),
                new EventSpec(EventType.Warning, reason)
        );
    }

    /**
     * Creates a new {@link EventType#Error} event with empty metadata.
     *
     * @return a new error {@code Event}
     */
    public static Event error () {
        return new Event(
                new ResourceMetadata(),
                new EventSpec(EventType.Error)
        );
    }

    /**
     * Creates a new {@link EventType#Error} event with the given reason.
     *
     * @param reason the event reason
     * @return a new error {@code Event} with the given reason
     */
    public static Event error (String reason) {
        return new Event(
                new ResourceMetadata(),
                new EventSpec(EventType.Error, reason)
        );
    }

    /**
     * Returns the event spec.
     *
     * @return the {@link EventSpec} instance
     */
    @Override
    public EventSpec getSpec() {
        return spec;
    }

    /**
     * Sets the event spec.
     *
     * @param spec the {@link EventSpec} to set
     */
    public void setSpec(EventSpec spec) {
        this.spec = spec;
    }

}
