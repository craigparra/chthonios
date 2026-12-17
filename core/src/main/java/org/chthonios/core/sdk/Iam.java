package org.chthonios.core.sdk;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.IAM_AUTHORIZATION;
import static org.chthonios.core.bus.Headers.IAM_OPERATION;
import static org.chthonios.core.bus.Headers.IAM_REALM;
import static org.chthonios.core.bus.Headers.IAM_STATUS;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_REALMS_SDK;

/**
 * Calls the operations of IAM's realms over the bus. They are the ones IAM offers over HTTP under
 * {@code /realms/{realm}}, with the same parameters, replies and refusals. The bus gives no extra trust: a call without
 * credentials is an anonymous one.
 *
 * <p>A service signs in with its client ID and secret, then uses the token it gets:</p>
 *
 * <pre>{@code
 * String basic = Iam.basic(clientId, clientSecret);
 * Iam.Reply token = iam.call("default", "token", basic, Map.of("grant_type", "client_credentials"));
 * if (token.status() != 200) {
 *     throw new IllegalStateException("IAM refused: " + token.body().get("error").asString());
 * }
 * String bearer = Iam.bearer(token.body().get("access_token").asString());
 * Iam.Reply groups = iam.call("default", "groups", bearer, Map.of("subject", "bob"));
 * }</pre>
 *
 * <p>No exception thrown here, and no text form of a reply, holds what was sent or what came back.</p>
 *
 * @since 1.0.0
 */
@Component("iamClient")
public class Iam extends AbstractClient {

    /** Builds the Authorization header for an OAuth client, encoding each part before joining them. */
    public static String basic(String id, String secret) {
        String pair = URLEncoder.encode(id, StandardCharsets.UTF_8) + ":"
                + URLEncoder.encode(secret, StandardCharsets.UTF_8);
        return "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.US_ASCII));
    }

    /** Builds the Authorization header for an access token or a personal access token. */
    public static String bearer(String token) {
        return "Bearer " + token;
    }

    @Value(IAM_QUEUE_URI_REALMS_SDK)
    private String uri;

    /**
     * What IAM answered.
     *
     * @param status the HTTP status, which is 400 or more for a refusal
     * @param body   the JSON, or null when the reply is empty, as for a 204 or a revoked token
     * @since 1.0.0
     */
    public record Reply(int status, JsonNode body) {

        /** Leaves the body out, because it may hold a token or a secret. */
        @Override
        public String toString() {
            return "Reply[status=" + status + "]";
        }
    }

    /**
     * Calls one operation and waits for the reply. A refusal is a reply, not an exception.
     *
     * @param realm         the realm's name, or null for {@code default}
     * @param operation     the operation, such as {@code token} or {@code admin.users.get}
     * @param authorization what the HTTP {@code Authorization} header would hold, such as {@code Bearer} and a token,
     *                      or null for an anonymous call
     * @param parameters    the operation's parameters by name, with those that HTTP has in the path; null means none.
     *                      Every one that HTTP has in the path, the query or a form must be text, also an ID that a
     *                      reply shows as a number. A list of texts sends a form or query parameter several times.
     * @return the reply
     * @throws InterruptedException if the call was interrupted
     * @throws IOException if the exchange failed. The original exception is omitted because it may contain credentials.
     */
    public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters)
            throws Exception {
        return call(realm, operation, authorization, parameters, null);
    }

    /** Calls an IAM operation with explicit correlation across workers. Null retains thread-based lookup. */
    public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters,
                      String correlationId) throws Exception {
        if (correlationId != null && (correlationId.isBlank() || correlationId.chars().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("Invalid IAM correlation");
        }
        Map<String, String> headers = new HashMap<>();
        putUnlessNull(headers, IAM_REALM, realm);
        putUnlessNull(headers, IAM_OPERATION, operation);
        putUnlessNull(headers, IAM_AUTHORIZATION, authorization);
        String body = write(parameters == null ? Map.of() : parameters);
        if (correlationId == null) {
            traceCorrelationId(uri, headers);
        } else {
            headers.put(CORRELATION_ID, correlationId);
        }

        Map<String, Object> replyHeaders = new HashMap<>();
        String reply;
        try {
            reply = requestRaw(uri, headers, body, replyHeaders::putAll);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedException("IAM request interrupted");
        } catch (org.apache.camel.ExchangeTimedOutException | java.net.SocketTimeoutException timeout) {
            throw new java.net.SocketTimeoutException("IAM request timed out");
        } catch (Exception e) {
            throw new IOException("IAM request failed");
        }
        if (replyHeaders.get(IAM_STATUS) == null) {
            throw new IllegalStateException("The reply has no status, so it is not from IAM's realms");
        }
        try {
            return new Reply(Integer.parseInt(replyHeaders.get(IAM_STATUS).toString()), read(reply));
        } catch (NumberFormatException e) {
            throw new IllegalStateException("IAM returned an invalid status");
        }
    }

    /**
     * {@inheritDoc}
     *
     * @return the URI of the queue for realm operations
     */
    @Override
    protected String getRemoteUri() {
        return uri;
    }

    private static void putUnlessNull(Map<String, String> headers, String name, String value) {
        if (value != null) {
            headers.put(name, value);
        }
    }

    // Jackson's exceptions can quote what they were reading or writing, so they are not passed on.
    private String write(Map<String, ?> parameters) {
        try {
            return objectMapper.writeValueAsString(parameters);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The parameters cannot be written as JSON");
        }
    }

    private JsonNode read(String reply) {
        if (reply == null || reply.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(reply);
        } catch (JacksonException e) {
            throw new IllegalStateException("The reply is not JSON");
        }
    }
}
