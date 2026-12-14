package org.chthonios.iac.bus.watcher;

import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.bus.AuthenticationDetailsProcessor;
import org.chthonios.core.bus.CorrelationProcessor;
import org.chthonios.iac.bus.ResourceEventUnmarshaller;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceEventContext;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.builder.RouteBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;

/**
 * Abstract base class for Apache Camel route builders that watch IAC resource events.
 *
 * <p>Consumes from the configured IAC event topic, filters events by API version, kind, and verb
 * (via overridable helper methods), then unmarshals and dispatches each event to the appropriate
 * lifecycle method ({@link #createResource}, {@link #updateResource}, {@link #deleteResource},
 * {@link #patchResource}, {@link #getResource}, {@link #executeResource}).</p>
 *
 * @since 1.0.0
 */
@Component
public abstract class AbstractResourceEventWatcher extends RouteBuilder implements ResourceEventWatcher, Processor {

    @Value(LOGGING_THROUGHPUT_PARAMS) protected String groupLoggingParameters;

    @Value(IAC_TOPIC_URI_EVENT) protected String eventsTopicUri;

    protected ObjectMapper objectMapper;
    @Autowired private AuthenticationDetailsProcessor identities;
    @Autowired private CorrelationProcessor correlation;
    @Autowired private ResourceEventUnmarshaller unmarshaller;

    /** Shares the trusted event's identity only for the duration of this handler, including unmarshalling. */
    protected final Processor eventProcessor() {
        return AuthenticationDetailsProcessor.isolated(correlation, identities, unmarshaller, this);
    }

    /**
     * Returns the API version this watcher handles, used for event filtering.
     *
     * @return the API version string (e.g. {@code iac.chthonios.org/v1})
     */
    public abstract String getApiVersion();

    /**
     * Returns the resource kind this watcher handles, or {@code *} to match all kinds.
     *
     * @return the resource kind string
     */
    public abstract String getKind();

    /**
     * Returns the URI of the JMS event topic from which this watcher consumes.
     *
     * @return the events topic URI
     */
    public String getEventsTopicUri() {
        return eventsTopicUri;
    }

    /**
     * Returns a unique watcher identifier used as the Camel route ID.
     *
     * @return the watcher ID string
     */
    public abstract String getWatcherId();

    /**
     * Returns the Jackson {@link ObjectMapper} used for deserialising event bodies.
     *
     * @return the object mapper
     */
    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }

    /**
     * Injects the Jackson {@link ObjectMapper}.
     *
     * @param objectMapper the object mapper to set
     */
    @Autowired
    public void setObjectMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Configures the Camel route that consumes from the IAC event topic, filters events,
     * unmarshals the body, and processes each event via {@link #process(Exchange)}.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .handled(true)
                .bean(EXCEPTION_PROCESSOR);

        from(getEventsTopicUri())
                .id(getWatcherId().concat(" Topic"))
                .description("Chthonios IAC Service - Events Topic - " + getWatcherId())
                .filter().method(getClass(), "filter")
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .process(eventProcessor())
                .end();
    }

    /**
     * Filters an exchange by API version, kind, and verb.
     *
     * @param exchange the Camel exchange carrying event headers
     * @return {@code true} if the event passes all filters and should be processed, {@code false} to drop it
     * @throws Exception if filter evaluation fails
     */
    protected boolean filter(Exchange exchange) throws Exception {
        if (filterApiVersion(exchange.getIn().getHeader(IAC_EVENT_API_VERSION, String.class))) {
            if (filterKind(exchange.getIn().getHeader(IAC_EVENT_KIND, String.class))) {
                return filterVerb(exchange.getIn().getHeader(IAC_EVENT_VERB, String.class));
            }
        }
        return false; // drop event;
    }

    /**
     * Returns {@code true} if the given API version matches this watcher's expected API version.
     *
     * @param apiVersion the API version from the event header
     * @return {@code true} if the event API version matches
     */
    protected boolean filterApiVersion(String apiVersion){
        return getApiVersion().equalsIgnoreCase(apiVersion);
    }

    /**
     * Returns {@code true} if the given kind matches this watcher's expected kind or if the watcher
     * accepts all kinds ({@code *}).
     *
     * @param kind the resource kind from the event header
     * @return {@code true} if the event kind matches
     */
    protected boolean filterKind(String kind){
        return getKind().equalsIgnoreCase(kind) || "*".equals(getKind());
    }

    /**
     * Returns {@code true} if the given verb should be processed. Override to restrict verbs.
     *
     * @param verb the event verb in lower-case
     * @return {@code true} to accept all verbs by default
     */
    protected boolean filterVerb(String verb){
        return true;
    }

    /**
     * Dispatches the event to the appropriate lifecycle method based on the IAC event verb header.
     *
     * @param exchange the Camel exchange whose body is the deserialised {@link Resource}
     * @throws Exception if dispatching or lifecycle method execution fails
     */
    public void process(Exchange exchange) throws Exception {
        Resource resource = exchange.getIn().getBody(Resource.class);
        var verb = exchange.getIn().getHeader(IAC_EVENT_VERB, String.class).toLowerCase();
        switch (verb) {
            case "get":
                getResource(resource);
                break;
            case "create":
                createResource(resource);
                break;
            case "update":
                updateResource(resource);
                break;
            case "delete":
                deleteResource(resource);
                break;
            case "patch":
                patchResource(resource);
                break;
            case "execute":
                executeResource(resource, verb);
                break;
        }
    }

    /**
     * Builds a {@link ResourceEventContext} from the current exchange, extracting resource, event metadata,
     * and authentication details.
     *
     * @param exchange the Camel exchange carrying the event headers and body
     * @return a fully populated {@link ResourceEventContext}
     * @throws Exception if context extraction or deserialisation fails
     */
    protected ResourceEventContext getResourceEventContext(Exchange exchange) throws Exception {
        Resource resource = exchange.getIn().getBody(Resource.class);
        resource.setId(exchange.getIn().getHeader(IAC_EVENT_RESOURCE_ID, String.class));
        var context  = exchange.getIn().getHeader(IAC_EVENT_EXEC_CONTEXT, String.class) != null ? exchange.getIn().getHeader(IAC_EVENT_EXEC_CONTEXT, String.class) : "null";
        var result = exchange.getIn().getHeader(IAC_EVENT_EXEC_RESULT, String.class) != null ? exchange.getIn().getHeader(IAC_EVENT_EXEC_RESULT, String.class) : "null";
        return new ResourceEventContext(
                resource,
                exchange.getIn().getHeader(IAC_EVENT_ID, String.class),
                Long.parseLong(exchange.getIn().getHeader(IAC_EVENT_TIMESTAMP, String.class)),
                exchange.getIn().getHeader(IAC_EVENT_VERB, String.class),
                exchange.getIn().getHeader(IAM_AUTH_SUBJECT, String.class),
                exchange.getProperty(EXCHANGE_PROPERTY_AUTH_DETAILS, AuthenticationDetails.class),
                exchange.getIn().getHeader(IAM_PASSPHRASE, String.class),
                objectMapper.readValue(context,Object.class),
                objectMapper.readValue(result,Object.class)
        );
    }
}
