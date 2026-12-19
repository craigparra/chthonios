package org.chthonios.user.link.gitlab;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.chthonios.user.spi.link.OAuthConnect;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One GitLab link instance. The external ID is the GitLab user ID. Admin links show a summary read from
 * {@code GET /api/v4/users/{id}}; users prove their own account through {@link GitLabConnect}. No messages here carry
 * IDs, tokens or GitLab responses, and nothing is logged.
 */
record GitLabLinkProvider(String name, HttpAdapter api, GitLabConnect connect) implements LinkProvider {
    /** A GitLab user ID as GitLab writes it: no sign, no leading zeros. */
    static final Pattern USER_ID = Pattern.compile("[1-9][0-9]{0,19}");
    /** Summary keys and the GitLab user fields they come from, in display order. Nothing else is read. */
    private static final List<Map.Entry<String, String>> SUMMARY = List.of(Map.entry("username", "username"),
            Map.entry("name", "name"), Map.entry("webUrl", "web_url"), Map.entry("state", "state"));
    private static final Map<String, String> ACCEPT_JSON = Map.of("Accept", "application/json");

    @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN, LinkMethod.OAUTH); }

    @Override public Optional<OAuthConnect> oauth() { return Optional.of(connect); }

    /** Only GitLab's own spelling of a user ID, so that {@code 0101} and {@code 101} cannot be two links. */
    @Override public String canonical(String externalId) {
        if (externalId == null || !USER_ID.matcher(externalId).matches()) {
            throw new IllegalArgumentException("Invalid GitLab user ID");
        }
        return externalId;
    }

    @Override public JsonNode summary(String externalId) throws LinkUnavailableException {
        if (externalId == null || !USER_ID.matcher(externalId).matches()) {
            throw new LinkUnavailableException("Unknown GitLab account");
        }
        var reply = call(api, new HttpRequestContext(ACCEPT_JSON, null, "GET", "/users/" + externalId, null));
        if (reply.status() == 404) throw new LinkUnavailableException("Unknown GitLab account");
        var user = reply.body();
        if (reply.status() / 100 != 2 || user == null || !user.isObject()) throw unusable();
        var summary = JsonNodeFactory.instance.objectNode();
        for (var field : SUMMARY) {
            var value = user.get(field.getValue());
            if (value != null && value.isString()) summary.put(field.getKey(), value.stringValue());
            else summary.putNull(field.getKey());
        }
        return summary;
    }

    /**
     * Sends one request through a {@code bus-http} adapter, whose connect and response timeouts bound it. Returns
     * only replies that carry an HTTP status.
     */
    static HttpResponseContext call(HttpAdapter adapter, HttpRequestContext request) throws LinkUnavailableException {
        HttpResponseContext reply;
        try {
            // Explicit correlation keeps profile worker threads free of thread-local state.
            var correlation = ThreadLocalState.hasCorrelationId()
                    ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString();
            reply = adapter.request(request, correlation).getBody();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new LinkUnavailableException("GitLab request interrupted");
        } catch (Exception failed) {
            throw new LinkUnavailableException("GitLab could not be reached");
        }
        if (reply == null) throw unusable();
        if (reply.status() == null) {
            var failure = reply.failure();
            if (failure != null && "TIMEOUT".equals(failure.code())) {
                throw new LinkUnavailableException("GitLab did not answer in time");
            }
            throw new LinkUnavailableException("GitLab could not be reached");
        }
        if (reply.failure() != null) throw unusable();
        return reply;
    }

    /** Returns the failure for a GitLab reply that cannot be used. */
    static LinkUnavailableException unusable() {
        return new LinkUnavailableException("GitLab answered unusably");
    }

    @Override public String toString() { return "GitLabLinkProvider"; }
}
