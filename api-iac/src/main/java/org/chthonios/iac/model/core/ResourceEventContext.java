package org.chthonios.iac.model.core;

import org.chthonios.core.model.auth.AuthenticationDetails;
import net.minidev.json.annotate.JsonIgnore;

/**
 * Contextual information associated with a resource lifecycle event. Captures the affected
 * resource, the event ID and timestamp, the verb that triggered the event, the authenticated
 * subject, authentication details, an optional execution passphrase, and the pre- and post-
 * execution context objects.
 *
 * @since 1.0.0
 */
public class ResourceEventContext {

    /** The resource that is the subject of the event. */
    public Resource resource;
    /** Unique identifier for this event. */
    public String id;
    /** Epoch milliseconds when this event was recorded. */
    public long timestamp;
    /** The verb that triggered the event (e.g. {@code create}, {@code update}). */
    public String verb;
    /** The authenticated principal that triggered the event. */
    public String subject;
    /** Full authentication details of the triggering principal. */
    public AuthenticationDetails authenticationDetails;
    /** Optional passphrase for encrypted resource operations; not serialised. */
    @JsonIgnore
    public String passphrase;
    /** The execution input context passed to advice actions. */
    public Object executeContext;
    /** The execution result returned by advice actions. */
    public Object executeResult;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResourceEventContext(){
    }

    /**
     * Constructs a fully-specified {@code ResourceEventContext}.
     *
     * @param resource              the affected resource
     * @param id                    the unique event identifier
     * @param timestamp             epoch milliseconds of the event
     * @param verb                  the verb that triggered the event
     * @param subject               the authenticated principal
     * @param authenticationDetails the authentication details
     * @param passphrase            the optional execution passphrase
     * @param executeContext        the execution input context
     * @param executeResult         the execution result
     */
    public ResourceEventContext(Resource resource, String id, long timestamp, String verb, String subject, AuthenticationDetails authenticationDetails, String passphrase, Object executeContext, Object executeResult) {
        this.resource = resource;
        this.id = id;
        this.timestamp = timestamp;
        this.verb = verb;
        this.subject = subject;
        this.authenticationDetails = authenticationDetails;
        this.passphrase = passphrase;
        this.executeContext = executeContext;
        this.executeResult = executeResult;
    }

    /**
     * Returns the affected resource.
     *
     * @return the {@link Resource} instance
     */
    public Resource getResource() {
        return resource;
    }

    /**
     * Sets the affected resource.
     *
     * @param resource the {@link Resource} to set
     */
    public void setResource(Resource resource) {
        this.resource = resource;
    }

    /**
     * Returns the unique event identifier.
     *
     * @return the event ID
     */
    public String getId() {
        return id;
    }

    /**
     * Sets the unique event identifier.
     *
     * @param id the event ID to set
     */
    public void setId(String id) {
        this.id = id;
    }

    /**
     * Returns the epoch milliseconds of the event.
     *
     * @return the timestamp
     */
    public long getTimestamp() {
        return timestamp;
    }

    /**
     * Sets the epoch milliseconds of the event.
     *
     * @param timestamp the timestamp to set
     */
    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    /**
     * Returns the verb that triggered the event.
     *
     * @return the verb string
     */
    public String getVerb() {
        return verb;
    }

    /**
     * Sets the verb that triggered the event.
     *
     * @param verb the verb string to set
     */
    public void setVerb(String verb) {
        this.verb = verb;
    }

    /**
     * Returns the authenticated principal that triggered the event.
     *
     * @return the subject string
     */
    public String getSubject() {
        return subject;
    }

    /**
     * Sets the authenticated principal that triggered the event.
     *
     * @param subject the subject string to set
     */
    public void setSubject(String subject) {
        this.subject = subject;
    }

    /**
     * Returns the full authentication details.
     *
     * @return the {@link AuthenticationDetails} instance
     */
    public AuthenticationDetails getAuthenticationDetails() {
        return authenticationDetails;
    }

    /**
     * Sets the full authentication details.
     *
     * @param authenticationDetails the {@link AuthenticationDetails} to set
     */
    public void setAuthenticationDetails(AuthenticationDetails authenticationDetails) {
        this.authenticationDetails = authenticationDetails;
    }

    /**
     * Returns the optional execution passphrase. Not serialised.
     *
     * @return the passphrase, or {@code null} if not set
     */
    public String getPassphrase() {
        return passphrase;
    }

    /**
     * Sets the optional execution passphrase.
     *
     * @param passphrase the passphrase to set
     */
    public void setPassphrase(String passphrase) {
        this.passphrase = passphrase;
    }

    /**
     * Returns the execution input context passed to advice actions.
     *
     * @return the execute context object
     */
    public Object getExecuteContext() {
        return executeContext;
    }

    /**
     * Sets the execution input context.
     *
     * @param executeContext the context object to set
     */
    public void setExecuteContext(Object executeContext) {
        this.executeContext = executeContext;
    }

    /**
     * Returns the execution result returned by advice actions.
     *
     * @return the execute result object
     */
    public Object getExecuteResult() {
        return executeResult;
    }

    /**
     * Sets the execution result.
     *
     * @param executeResult the result object to set
     */
    public void setExecuteResult(Object executeResult) {
        this.executeResult = executeResult;
    }

    @Override
    public String toString() {
        return "ResourceEventContext{" +
                "resource=" + resource +
                ", id='" + id + '\'' +
                ", timestamp='" + timestamp + '\'' +
                ", verb='" + verb + '\'' +
                ", subject='" + subject + '\'' +
                ", authenticationDetails=" + authenticationDetails +
                ", passphrase='" + passphrase + '\'' +
                ", executeContext=" + executeContext +
                ", executeResult=" + executeResult +
                '}';
    }
}
