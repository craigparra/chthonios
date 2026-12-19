package org.chthonios.message.provider.teams;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.message.spi.DeliveryOutcome;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.Map;
import java.util.Set;

/**
 * Bot Framework connector, reached through a bus-http adapter whose origin is the service URL's origin. The adapter
 * holds the OAuth client-credentials strategy; the path prefix is the service URL's own.
 */
record Connector(HttpAdapter adapter, String basePath) {
    private static final Set<String> BEFORE_SUBMISSION = Set.of(
            "INVALID_REQUEST", "REPRESENTATION", "SIZE", "CAPACITY", "AUTHENTICATION", "CONNECT");
    private static final DeliveryOutcome FAILED = new DeliveryOutcome("failed", null, "rejected");
    private static final DeliveryOutcome UNKNOWN = new DeliveryOutcome("unknown", null, "unconfirmed");

    /** An outcome, and whether the connector answered 404 (the conversation it was given doesn't exist). */
    record Posted(DeliveryOutcome outcome, boolean missing) {}

    /** Posts text to a conversation and returns the outcome. */
    DeliveryOutcome post(String conversationId, String text, String correlationId) {
        return attempt(conversationId, text, correlationId).outcome();
    }

    /** Posts text to a conversation, also reporting whether the conversation no longer exists. */
    Posted attempt(String conversationId, String text, String correlationId) {
        // The Bot Framework fills the sender from the bearer token, so only type and text are sent.
        var body = JsonNodeFactory.instance.objectNode().put("type", "message").put("text", text);
        var request = new HttpRequestContext(Map.of("Content-Type", "application/json"), null, "POST",
                basePath + "/v3/conversations/" + conversationId + "/activities", null).withJson(body);
        try {
            var reply = adapter.request(request, correlationId).getBody();
            return new Posted(outcome(reply), Integer.valueOf(404).equals(reply.status()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Posted(UNKNOWN, false);
        } catch (Exception lost) {
            return new Posted(UNKNOWN, false);
        }
    }

    private static DeliveryOutcome outcome(HttpResponseContext reply) {
        var status = reply.status();
        if (status == null) return BEFORE_SUBMISSION.contains(reply.failure().code()) ? FAILED : UNKNOWN;
        // A 408 says the connector gave up waiting for the request, so it may still have been processed.
        if (status == 408) return UNKNOWN;
        if (status >= 400 && status < 500) return FAILED;
        if (reply.failure() != null || status < 200 || status >= 300) return UNKNOWN;
        var id = reply.body() == null ? null : reply.body().path("id");
        return id != null && id.isString() && !id.stringValue().isBlank()
                ? new DeliveryOutcome("accepted", id.stringValue(), null) : UNKNOWN;
    }
}
