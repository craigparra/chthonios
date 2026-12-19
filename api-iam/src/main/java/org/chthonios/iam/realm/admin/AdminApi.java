package org.chthonios.iam.realm.admin;

import org.chthonios.iam.realm.web.Refusal;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.admin.AdminReplies.AdminClient;
import org.chthonios.iam.realm.admin.AdminReplies.AdminClientSecret;
import org.chthonios.iam.realm.admin.AdminReplies.AdminGrant;
import org.chthonios.iam.realm.admin.AdminReplies.AdminGroup;
import org.chthonios.iam.realm.admin.AdminReplies.AdminUser;
import org.chthonios.iam.realm.admin.AdminReplies.Saved;
import org.chthonios.iam.realm.admin.AdminRequests.ClientRequest;
import org.chthonios.iam.realm.admin.AdminRequests.GrantRequest;
import org.chthonios.iam.realm.admin.AdminRequests.GroupRequest;
import org.chthonios.iam.realm.admin.AdminRequests.UserRequest;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.pat.Pat;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.StrictJson;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Administers users, groups, grants, clients, PATs and keys in the database. What the realm's settings hold is
 * neither listed nor changed. Everything needs a token for IAM with the scope {@code iam:admin}, which a service that
 * acts for a user may not use.
 *
 * @since 1.0.0
 */
@Tag(name = "IAM realms", description = "Tokens, users, groups, grants and clients of a realm. The OAuth 2.0 and OpenID "
        + "Connect endpoints are not listed here: each realm describes its own at /.well-known/openid-configuration.")
@ApiResponse(responseCode = "401", description = "The token is missing, invalid, expired or from another realm", content = @Content(schema = @Schema(implementation = Refusal.class)))
@ApiResponse(responseCode = "403", description = "The token is not for IAM or lacks the scope, or this kind of caller may not do this", content = @Content(schema = @Schema(implementation = Refusal.class)))
@RestController
@RequestMapping(IAM_API_PATH)
public class AdminApi {

    private static final String PATH = "/admin";
    private static final String TOKENS = PATH + "/tokens";
    private static final String TOKEN = TOKENS + "/{id}";
    private static final String USERS = PATH + "/users";
    private static final String USER = USERS + "/{username}";
    private static final String GROUPS = PATH + "/groups";
    private static final String GROUP = GROUPS + "/{name}";
    private static final String GRANTS = PATH + "/grants";
    private static final String GRANT = GRANTS + "/{id}";
    private static final String CLIENTS = PATH + "/clients";
    private static final String CLIENT = CLIENTS + "/{clientId}";
    private static final String CLIENT_SECRET = CLIENT + "/secret";
    private static final String ROTATE = PATH + "/keys/rotate";

    /** The paths of the endpoints within a realm, by method. */
    public static final Map<HttpMethod, List<String>> ENDPOINTS = Map.of(
            HttpMethod.GET, List.of(TOKENS, USERS, USER, GROUPS, GROUP, GRANTS, CLIENTS, CLIENT),
            HttpMethod.PUT, List.of(USER, GROUP, CLIENT),
            HttpMethod.POST, List.of(GRANTS, CLIENT_SECRET, ROTATE),
            HttpMethod.DELETE, List.of(TOKEN, USER, GROUP, GRANT, CLIENT));

    private static final String REALM = "/realms/{realm}";
    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final String SCOPE = "iam:admin";

    private final PatAdmin pats;
    private final UserAdmin users;
    private final GroupAdmin groups;
    private final GrantAdmin grants;
    private final ClientAdmin clients;
    private final RealmKeys keys;
    private final AdminChanges changes;
    private final String audience;

    /**
     * @param pats     the keeper of personal access tokens
     * @param users    the keeper of users
     * @param groups   the keeper of groups
     * @param grants   the keeper of grants
     * @param clients  the keeper of clients
     * @param keys     the realms' signing keys
     * @param changes  what logs the rotation of a key
     * @param audience IAM's own audience
     */
    AdminApi(PatAdmin pats, UserAdmin users, GroupAdmin groups, GrantAdmin grants, ClientAdmin clients,
             RealmKeys keys, AdminChanges changes, @Value(AUDIENCE_IAM) String audience) {
        this.pats = pats;
        this.users = users;
        this.groups = groups;
        this.grants = grants;
        this.clients = clients;
        this.keys = keys;
        this.changes = changes;
        this.audience = audience;
    }

    /**
     * @param query the query parameters, including the required username in {@code user}
     * @return the user's unrevoked personal access tokens without their secrets
     */
    @InRealm
    @ApiResponse(responseCode = "400", description = "The request is malformed, or a value is missing or not allowed", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "List a user's personal access tokens", parameters =
            @Parameter(name = "user", in = ParameterIn.QUERY, required = true, description = "The owner's username"))
    @GetMapping(value = REALM + TOKENS, produces = JSON)
    public List<Pat> listTokens(@Parameter(hidden = true) @RequestParam MultiValueMap<String, String> query) {
        return pats.list(realm(), query.getOrDefault("user", List.of()));
    }

    /**
     * Revokes one personal access token of any user in this realm.
     *
     * @param id the token's ID
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @Operation(summary = "Revoke a personal access token")
    @DeleteMapping(REALM + TOKEN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeToken(@Parameter(description = "The token's ID, not the token") @PathVariable("id") String id) {
        pats.revoke(admin(), id);
    }

    /**
     * @return every user in the database, by name
     */
    @InRealm
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "List the database's users")
    @GetMapping(value = REALM + USERS, produces = JSON)
    public List<AdminUser> listUsers() {
        return users.list(realm());
    }

    /**
     * @param username the user, whatever the capitals
     * @return the user
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "Show a user")
    @GetMapping(value = REALM + USER, produces = JSON)
    public AdminUser getUser(@Parameter(description = "The user's name") @PathVariable("username") String username) {
        return users.get(realm(), username);
    }

    /**
     * Creates or replaces a user. Without a password, a user who is replaced keeps the old one.
     *
     * @param username the user, whatever the capitals
     * @param body     a {@link UserRequest} as JSON
     * @return the user, with 201 when there was none before
     */
    @InRealm
    @ApiResponse(responseCode = "400", description = "The request is malformed, or a value is missing or not allowed", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Replaced", content = @Content(schema = @Schema(implementation = AdminUser.class)))
    @ApiResponse(responseCode = "201", description = "Created", content = @Content(schema = @Schema(implementation = AdminUser.class)))
    @Operation(summary = "Create or replace a user",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = UserRequest.class))))
    @PutMapping(value = REALM + USER, consumes = JSON, produces = JSON)
    public ResponseEntity<AdminUser> putUser(@Parameter(description = "The user's name") @PathVariable("username") String username,
                                             @RequestBody(required = false) byte[] body) {
        return saved(users.put(admin(), username, StrictJson.read(body, UserRequest.class)));
    }

    /**
     * Deletes a user with their memberships and grants, and revokes their personal access tokens.
     *
     * @param username the user, whatever the capitals
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @Operation(summary = "Delete a user and all they were given")
    @DeleteMapping(REALM + USER)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteUser(@Parameter(description = "The user's name") @PathVariable("username") String username) {
        users.delete(admin(), username);
    }

    /**
     * @return every group in the database, by name
     */
    @InRealm
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "List the database's groups")
    @GetMapping(value = REALM + GROUPS, produces = JSON)
    public List<AdminGroup> listGroups() {
        return groups.list(realm());
    }

    /**
     * @param name the group
     * @return the group
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "Show a group")
    @GetMapping(value = REALM + GROUP, produces = JSON)
    public AdminGroup getGroup(@Parameter(description = "The group's name") @PathVariable("name") String name) {
        return groups.get(realm(), name);
    }

    /**
     * Creates a group or replaces its members.
     *
     * @param name the group
     * @param body a {@link GroupRequest} as JSON
     * @return the group, with 201 when there was none before
     */
    @InRealm
    @ApiResponse(responseCode = "400", description = "The request is malformed, or a value is missing or not allowed", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Replaced", content = @Content(schema = @Schema(implementation = AdminGroup.class)))
    @ApiResponse(responseCode = "201", description = "Created", content = @Content(schema = @Schema(implementation = AdminGroup.class)))
    @Operation(summary = "Create a group or replace its members",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = GroupRequest.class))))
    @PutMapping(value = REALM + GROUP, consumes = JSON, produces = JSON)
    public ResponseEntity<AdminGroup> putGroup(@Parameter(description = "The group's name") @PathVariable("name") String name,
                                               @RequestBody(required = false) byte[] body) {
        return saved(groups.put(admin(), name, StrictJson.read(body, GroupRequest.class)));
    }

    /**
     * Deletes a group with its members and the grants naming it.
     *
     * @param name the group
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @Operation(summary = "Delete a group and all it was given")
    @DeleteMapping(REALM + GROUP)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteGroup(@Parameter(description = "The group's name") @PathVariable("name") String name) {
        groups.delete(admin(), name);
    }

    /**
     * @return every grant in the database, oldest first
     */
    @InRealm
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "List the database's grants")
    @GetMapping(value = REALM + GRANTS, produces = JSON)
    public List<AdminGrant> listGrants() {
        return grants.list(realm());
    }

    /**
     * Creates a grant. A user or group has one grant for each audience.
     *
     * @param body a {@link GrantRequest} as JSON
     * @return the grant
     */
    @InRealm
    @ApiResponse(responseCode = "400", description = "The request is malformed, or a value is missing or not allowed", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "409", description = "The grant exists already", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @Operation(summary = "Grant scopes to a user or group",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = GrantRequest.class))))
    @PostMapping(value = REALM + GRANTS, consumes = JSON, produces = JSON)
    @ResponseStatus(HttpStatus.CREATED)
    public AdminGrant createGrant(@RequestBody(required = false) byte[] body) {
        return grants.create(admin(), StrictJson.read(body, GrantRequest.class));
    }

    /**
     * @param id the grant's ID
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @Operation(summary = "Delete a grant")
    @DeleteMapping(REALM + GRANT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteGrant(@Parameter(description = "The grant's ID") @PathVariable("id") String id) {
        grants.delete(admin(), id);
    }

    /**
     * @return every client in the database, by ID
     */
    @InRealm
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "List the database's clients")
    @GetMapping(value = REALM + CLIENTS, produces = JSON)
    public List<AdminClient> listClients() {
        return clients.list(realm());
    }

    /**
     * @param clientId the client's ID
     * @return the client, without its secret
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "Show a client")
    @GetMapping(value = REALM + CLIENT, produces = JSON)
    public AdminClient getClient(@Parameter(description = "The client's ID") @PathVariable("clientId") String clientId) {
        return clients.get(realm(), clientId);
    }

    /**
     * Creates a client, or replaces all but the secret of one that exists.
     *
     * @param clientId the client's ID
     * @param body     a {@link ClientRequest} as JSON
     * @return the client, with 201 and its secret when there was none before
     */
    @InRealm
    @ApiResponse(responseCode = "400", description = "The request is malformed, or a value is missing or not allowed", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "409", description = "The settings hold that client", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Replaced", content = @Content(schema = @Schema(implementation = AdminClient.class)))
    @ApiResponse(responseCode = "201", description = "Created", content = @Content(schema = @Schema(implementation = AdminClient.class)))
    @Operation(summary = "Create or replace a client. The secret is shown only when the client is created",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = ClientRequest.class))))
    @PutMapping(value = REALM + CLIENT, consumes = JSON, produces = JSON)
    public ResponseEntity<AdminClient> putClient(@Parameter(description = "The client's ID") @PathVariable("clientId") String clientId,
                                                 @RequestBody(required = false) byte[] body) {
        return saved(clients.put(admin(), clientId, StrictJson.read(body, ClientRequest.class)));
    }

    /**
     * @param clientId the client's ID
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @Operation(summary = "Delete a client")
    @DeleteMapping(REALM + CLIENT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteClient(@Parameter(description = "The client's ID") @PathVariable("clientId") String clientId) {
        clients.delete(admin(), clientId);
    }

    /**
     * Gives a client a new secret. The old one stops working at once.
     *
     * @param clientId the client's ID
     * @return the new secret, which is not shown again
     */
    @InRealm
    @ApiResponse(responseCode = "404", description = "The realm has no such entry", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "Replace a client's secret")
    @PostMapping(value = REALM + CLIENT_SECRET, produces = JSON)
    public AdminClientSecret replaceSecret(@Parameter(description = "The client's ID") @PathVariable("clientId") String clientId) {
        return clients.replaceSecret(admin(), clientId);
    }

    /** Replaces the realm's signing key. Tokens signed with the old one stay valid until they expire. */
    @InRealm
    @Operation(summary = "Replace the realm's signing key")
    @PostMapping(REALM + ROTATE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rotateKeys() {
        Caller admin = admin();
        keys.rotate(admin.realm());
        changes.log(admin, "admin.keys.rotate", admin.realm().algorithm());
    }

    private Realm realm() {
        return admin().realm();
    }

    private Caller admin() {
        Caller caller = Caller.current();
        caller.requireNoActor();
        caller.require(audience, SCOPE);
        return caller;
    }

    private static <T> ResponseEntity<T> saved(Saved<T> saved) {
        return ResponseEntity.status(saved.created() ? HttpStatus.CREATED : HttpStatus.OK).body(saved.entry());
    }

    /** Documents the part of the path that the endpoints read from the caller's token instead. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name")
    private @interface InRealm {
    }
}
