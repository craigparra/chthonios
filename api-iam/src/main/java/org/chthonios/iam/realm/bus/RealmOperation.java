package org.chthonios.iam.realm.bus;

import org.springframework.http.HttpMethod;

import java.util.Optional;
import java.util.stream.Stream;

import static org.chthonios.iam.realm.bus.RealmOperation.Kind.FORM;
import static org.chthonios.iam.realm.bus.RealmOperation.Kind.JSON;
import static org.chthonios.iam.realm.bus.RealmOperation.Kind.QUERY;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

/**
 * Every operation a message may ask for, and the request it stands for. Nothing else can be called over the bus.
 *
 * @since 1.0.0
 */
enum RealmOperation {

    DEVICE_AUTHORIZE("device.authorize", POST, "/oauth2/device_authorization", FORM),
    TOKEN("token", POST, "/oauth2/token", FORM),
    INTROSPECT("introspect", POST, "/oauth2/introspect", FORM),
    REVOKE("revoke", POST, "/oauth2/revoke", FORM),
    USERINFO("userinfo", GET, "/userinfo", QUERY),
    GROUPS("groups", GET, "/groups", QUERY),
    DIRECTORY("directory", GET, "/directory", QUERY),
    IDENTITIES("identities", GET, "/identities", QUERY),
    JWKS("jwks", GET, "/oauth2/jwks", QUERY),
    DISCOVERY("discovery", GET, "/.well-known/openid-configuration", QUERY),

    BROWSER_START("browser.start", POST, "/browser/start", JSON),
    BROWSER_COMPLETE("browser.complete", POST, "/browser/complete", JSON),
    BROWSER_RESOLVE("browser.resolve", POST, "/browser/resolve", JSON),

    TOKENS_LIST("tokens.list", GET, "/tokens", QUERY),
    TOKENS_ISSUE("tokens.issue", POST, "/tokens", JSON),
    TOKENS_REVOKE("tokens.revoke", DELETE, "/tokens/{id}", QUERY),

    ADMIN_TOKENS_LIST("admin.tokens.list", GET, "/admin/tokens", QUERY),
    ADMIN_TOKENS_REVOKE("admin.tokens.revoke", DELETE, "/admin/tokens/{id}", QUERY),
    ADMIN_USERS_LIST("admin.users.list", GET, "/admin/users", QUERY),
    ADMIN_USERS_GET("admin.users.get", GET, "/admin/users/{username}", QUERY),
    ADMIN_USERS_PUT("admin.users.put", PUT, "/admin/users/{username}", JSON),
    ADMIN_USERS_DELETE("admin.users.delete", DELETE, "/admin/users/{username}", QUERY),
    ADMIN_GROUPS_LIST("admin.groups.list", GET, "/admin/groups", QUERY),
    ADMIN_GROUPS_GET("admin.groups.get", GET, "/admin/groups/{name}", QUERY),
    ADMIN_GROUPS_PUT("admin.groups.put", PUT, "/admin/groups/{name}", JSON),
    ADMIN_GROUPS_DELETE("admin.groups.delete", DELETE, "/admin/groups/{name}", QUERY),
    ADMIN_GRANTS_LIST("admin.grants.list", GET, "/admin/grants", QUERY),
    ADMIN_GRANTS_CREATE("admin.grants.create", POST, "/admin/grants", JSON),
    ADMIN_GRANTS_DELETE("admin.grants.delete", DELETE, "/admin/grants/{id}", QUERY),
    ADMIN_CLIENTS_LIST("admin.clients.list", GET, "/admin/clients", QUERY),
    ADMIN_CLIENTS_GET("admin.clients.get", GET, "/admin/clients/{clientId}", QUERY),
    ADMIN_CLIENTS_PUT("admin.clients.put", PUT, "/admin/clients/{clientId}", JSON),
    ADMIN_CLIENTS_DELETE("admin.clients.delete", DELETE, "/admin/clients/{clientId}", QUERY),
    ADMIN_CLIENTS_SECRET("admin.clients.secret", POST, "/admin/clients/{clientId}/secret", QUERY),
    ADMIN_KEYS_ROTATE("admin.keys.rotate", POST, "/admin/keys/rotate", QUERY);

    /** The name a message gives it. */
    final String operation;
    final HttpMethod method;
    /** The path within the realm. A part in braces comes from the message's field of that name. */
    final String path;
    final Kind kind;

    RealmOperation(String operation, HttpMethod method, String path, Kind kind) {
        this.operation = operation;
        this.method = method;
        this.path = path;
        this.kind = kind;
    }

    /**
     * @param operation the name a message gives, or null
     * @return the operation, or empty when there is none by exactly that name
     */
    static Optional<RealmOperation> find(String operation) {
        return Stream.of(values()).filter(known -> known.operation.equals(operation)).findFirst();
    }

    /** Where the fields that are not in the path go. */
    enum Kind {
        /** A form in the request's body. */
        FORM,
        /** The query. An endpoint that takes nothing ignores it, as it does over HTTP. */
        QUERY,
        /** A JSON object in the request's body. */
        JSON
    }
}
