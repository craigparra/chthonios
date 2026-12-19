package org.chthonios.user.link.jira;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkUnavailableException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One Jira Cloud site. The external ID is the Atlassian account ID, which an administrator asserts. It gives a
 * summary only: no address and no matches. No message here carries an ID or a reply, and nothing is logged.
 */
record JiraLinkProvider(String name, HttpAdapter api) implements LinkProvider {
    private static final Pattern ACCOUNT = Pattern.compile("[A-Za-z0-9:_-]{1,128}");
    /** What Jira calls an account whose record it has lost. It names nobody. */
    private static final String LOST = "unknown";
    private static final Map<String, String> ACCEPT_JSON = Map.of("Accept", "application/json");

    @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN); }

    @Override public String canonical(String externalId) {
        if (!account(externalId)) throw new IllegalArgumentException("Invalid Atlassian account ID");
        return externalId;
    }

    private static boolean account(String id) {
        return id != null && ACCOUNT.matcher(id).matches() && !LOST.equalsIgnoreCase(id);
    }

    /** The account's display name and whether it is active. An inactive account still has a summary. */
    @Override public JsonNode summary(String externalId) throws LinkUnavailableException {
        if (!account(externalId)) throw new LinkUnavailableException("Unknown Jira account");
        var reply = call("/user", Map.of("accountId", externalId));
        if (reply.status() == 404) throw new LinkUnavailableException("Unknown Jira account");
        var user = reply.body();
        // Jira answers 200 with another ID, and made-up fields, for a record it has lost.
        if (reply.status() != 200 || user == null || !user.isObject()
                || !externalId.equals(text(user, "accountId")) || !user.path("active").isBoolean()) {
            throw unusable();
        }
        return JsonNodeFactory.instance.objectNode().put("displayName", text(user, "displayName"))
                .put("active", user.get("active").booleanValue());
    }

    /** Returns only replies that carry an HTTP status. The adapter's timeouts bound the call. */
    private HttpResponseContext call(String path, Map<String, String> query) throws LinkUnavailableException {
        HttpResponseContext reply;
        try {
            // Explicit correlation keeps profile worker threads free of thread-local state.
            var correlation = ThreadLocalState.hasCorrelationId()
                    ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString();
            reply = api.request(new HttpRequestContext(ACCEPT_JSON, query, "GET", path, null), correlation).getBody();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new LinkUnavailableException("Jira request interrupted");
        } catch (Exception failed) {
            throw new LinkUnavailableException("Jira could not be reached");
        }
        if (reply == null || reply.status() == null) {
            var late = reply != null && reply.failure() != null && "TIMEOUT".equals(reply.failure().code());
            throw new LinkUnavailableException(late ? "Jira did not answer in time" : "Jira could not be reached");
        }
        if (reply.failure() != null) throw unusable();
        return reply;
    }

    private static LinkUnavailableException unusable() {
        return new LinkUnavailableException("Jira answered unusably");
    }

    /** The field's text, or null when it is missing, blank or not text. */
    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value != null && value.isString() && !value.stringValue().isBlank() ? value.stringValue() : null;
    }

    @Override public String toString() { return "JiraLinkProvider"; }
}
