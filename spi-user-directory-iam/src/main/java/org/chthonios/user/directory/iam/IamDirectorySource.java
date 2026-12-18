package org.chthonios.user.directory.iam;

import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.SourceUnavailableException;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads the users a realm keeps in IAM, its {@code file} and {@code db} users, through IAM's {@code directory}
 * operation. Their anchor is IAM's {@code id}, and they belong to no groups here. Any refusal, failure or reply that
 * is not a complete, well-formed list fails the scan, so a short answer is never taken for a realm that shrank.
 * Messages never hold what was sent or what came back.
 *
 * @since 1.0.0
 */
public final class IamDirectorySource implements DirectorySource {

    private static final String SCOPE = "iam:directory";

    private final String name;
    private final Iam iam;
    private final Map<String, String> grant;
    private final String basic;

    /**
     * @param name     the instance's name
     * @param iam      the bus client for IAM's realms
     * @param audience IAM's audience
     * @param basic    the client's {@code Basic} credentials
     */
    IamDirectorySource(String name, Iam iam, String audience, String basic) {
        this.name = name;
        this.iam = iam;
        this.grant = Map.of("grant_type", "client_credentials", "resource", audience, "scope", SCOPE);
        this.basic = basic;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public DirectoryScan scan(String realm) throws SourceUnavailableException {
        JsonNode token = call(realm, "token", basic, grant);
        JsonNode access = token.path("access_token");
        if (!token.path("token_type").isString() || !"Bearer".equalsIgnoreCase(token.path("token_type").stringValue())
                || !access.isString() || access.stringValue().isBlank()) {
            throw new SourceUnavailableException("IAM gave no usable token for the directory");
        }
        JsonNode users = call(realm, "directory", Iam.bearer(access.stringValue()), Map.of());
        if (!users.isArray()) {
            throw new SourceUnavailableException("IAM's directory reply is not a list");
        }
        List<SourcePrincipal> principals = new ArrayList<>();
        Set<String> subjects = new HashSet<>();
        for (JsonNode user : users) {
            SourcePrincipal principal = principal(user);
            if (!subjects.add(principal.subject().toLowerCase(Locale.ROOT))) {
                throw new SourceUnavailableException("IAM's directory reply lists a subject twice");
            }
            principals.add(principal);
        }
        return new DirectoryScan(principals, List.of());
    }

    @Override
    public String toString() {
        return "IamDirectorySource[" + name + "]";
    }

    private JsonNode call(String realm, String operation, String authorization, Map<String, ?> parameters)
            throws SourceUnavailableException {
        Iam.Reply reply;
        try {
            reply = iam.call(realm, operation, authorization, parameters);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SourceUnavailableException("IAM's " + operation + " call was interrupted");
        } catch (Exception e) {
            throw new SourceUnavailableException("IAM's " + operation + " call failed");
        }
        if (reply == null || reply.status() != 200 || reply.body() == null) {
            throw new SourceUnavailableException("IAM refused the " + operation + " call with status "
                    + (reply == null ? "unknown" : reply.status()));
        }
        return reply.body();
    }

    private static SourcePrincipal principal(JsonNode user) throws SourceUnavailableException {
        if (!user.isObject() || !text(user.get("subject")) || !text(user.get("id"))
                || !optionalText(user.get("displayName")) || !optionalText(user.get("email"))
                || user.get("serviceAccount") == null || !user.get("serviceAccount").isBoolean()) {
            throw new SourceUnavailableException("IAM's directory reply holds an invalid user");
        }
        return new SourcePrincipal(user.get("subject").stringValue(), user.get("id").stringValue(),
                user.get("serviceAccount").booleanValue() ? PrincipalKind.SERVICE : PrincipalKind.PERSON,
                value(user.get("displayName")), value(user.get("email")), null, null, null, null, null, null, null,
                null);
    }

    private static boolean text(JsonNode node) {
        return node != null && node.isString() && !node.stringValue().isBlank();
    }

    private static boolean optionalText(JsonNode node) {
        return node == null || node.isNull() || node.isString();
    }

    private static String value(JsonNode node) {
        return node == null || node.isNull() ? null : node.stringValue();
    }
}
