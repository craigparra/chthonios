package org.chthonios.iam.realm.bus;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Iam.Reply;
import org.chthonios.iam.conf.SwitchableSource;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.browser.SessionStore;
import org.chthonios.iam.realm.key.RealmKeys;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.chthonios.iam.realm.oauth.CodeGrant.ApprovedGrant;
import org.chthonios.iam.realm.oauth.DeviceGrant;
import org.chthonios.iam.realm.oauth.RefreshFamilies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAM;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sends each request to one running application over HTTP and over the bus, and compares what comes back. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "chthonios.service.iam.applications.compute.machine-client=iac")
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class ContractTest {

    private static final Set<String> VARYING = Set.of("access_token", "token", "id", "iat", "nbf", "exp", "jti",
            "device_code", "user_code", "secret", "refresh_token", "authorization_url", "state");
    private static final List<String> TABLES = List.of("realm_users", "realm_groups", "realm_group_members",
            "realm_grants", "realm_grant_scopes", "realm_clients", "realm_client_access", "tokens", "token_audience",
            "token_roles", "token_scopes", "refresh_families", "device_grants");
    private static final String EXCHANGE = "urn:ietf:params:oauth:grant-type:token-exchange";
    private static final String USERNAME = "urn:chthonios:params:oauth:token-type:username";
    private static final String VIEWER = basic("viewer", "viewer-secret");
    private static final String BOB = basic("bob", "bobspassword");
    private static final long EXPIRES = Instant.now().plusSeconds(86_400).toEpochMilli();

    private static final String TOKEN = "POST /oauth2/token form";
    private static final String INTROSPECT = "POST /oauth2/introspect form";
    private static final String REVOKE = "POST /oauth2/revoke form";
    private static final String GROUPS = "GET /groups query";
    private static final String ISSUE = "POST /tokens json";
    private static final String PUT_USER = "PUT /admin/users/{username} json";
    private static final String PUT_GROUP = "PUT /admin/groups/{name} json";
    private static final String PUT_CLIENT = "PUT /admin/clients/{clientId} json";
    private static final String GRANT = "POST /admin/grants json";

    /** Something worked out just before a request is sent, once for each interface. */
    private interface Lazy<T> {
        T of(ContractTest test) throws Exception;
    }

    /**
     * One request. {@code http} is the method, the path in the realm, and where the fields that are not in the path
     * go. A {@link Lazy} field is worked out after {@code before} has run.
     */
    private record Case(String name, int status, String realm, String operation, String http, Lazy<String> credentials,
                        Map<String, Object> fields, Lazy<?> before) {

        Case after(Lazy<?> step) {
            return new Case(name, status, realm, operation, http, credentials, fields, step);
        }

        @Override
        public String toString() {
            return operation + ": " + name;
        }
    }

    @Value("${local.server.port}")
    private int port;
    @Autowired
    private Iam bus;
    @Autowired
    private RefreshFamilies families;
    @Autowired
    private DeviceGrant devices;
    @Autowired
    private SessionStore sessions;
    @Autowired
    private org.chthonios.iam.realm.Realms realms;
    @Autowired
    private RealmKeys keys;
    @Autowired
    private SwitchableSource switchable;
    @Autowired
    private ObjectMapper json;
    @Autowired
    @Qualifier("realmSecurityFilterChain")
    private SecurityFilterChain chain;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate jdbc;
    private RestClient http;

    private String approvedDevice() {
        String handle = sessions.open("default", "dual", false);
        AuthorizationServerContextHolder.setContext(new RealmContext(realms.find("default").orElseThrow(), null));
        try {
            var codes = devices.begin("chth-cli", "https://compute.example.org", Set.of("iac:read"), false);
            devices.decide(codes.userCode(), handle, true);
            return codes.deviceCode();
        } finally {
            AuthorizationServerContextHolder.resetContext();
            sessions.revoke("default", handle, false);
        }
    }

    private String fresh() {
        return families.start(new ApprovedGrant("default", "dual", "chth-cli", "https://compute.example.org",
                Set.of("iac:read"), "approved", Instant.now()), false);
    }

    @BeforeEach
    void setUp() {
        DefaultUriBuilderFactory uris = new DefaultUriBuilderFactory("http://localhost:" + port);
        uris.setEncodingMode(DefaultUriBuilderFactory.EncodingMode.TEMPLATE_AND_VALUES);
        http = RestClient.builder().uriBuilderFactory(uris).requestFactory(new JdkClientHttpRequestFactory()).build();
        clean();
    }

    // Other test classes share this database.
    @AfterEach
    void clean() {
        switchable.available(true);
        TABLES.forEach(table -> jdbc.update("delete from " + table));
    }

    private static Case staff(String name, int status, String operation, String http, Map<String, Object> fields) {
        return new Case(name, status, "staff", operation, http, ContractTest::head, fields, test -> null);
    }

    private static Case as(String credentials, String name, int status, String operation, String http,
                           Map<String, Object> fields) {
        return new Case(name, status, "default", operation, http, test -> credentials, fields, test -> null);
    }

    private static Case asBob(String name, int status, String operation, String http, Map<String, Object> fields) {
        return new Case(name, status, "default", operation, http, ContractTest::bob, fields, test -> null);
    }

    private static List<String> members(String name) {
        return IntStream.range(0, 5_000).mapToObj(i -> name + i).toList();
    }

    private static Lazy<?> admin(String http, Map<String, Object> fields) {
        return test -> test.done(test.overHttp("staff", http, test.head(), fields));
    }

    private static Map<String, Object> client(String id) {
        return Map.of("clientId", id, "audiences", List.of(IAM), "scopes", List.of("iam:groups"));
    }

    private static Map<String, Object> grant(Object audience) {
        return Map.of("group", "readers", "audience", audience, "scopes", List.of("iac:read"));
    }

    static List<Case> cases() {
        Lazy<?> carol = admin(PUT_USER, Map.of("username", "carol", "password", "correct horse"));
        Lazy<?> team = admin(PUT_GROUP, Map.of("name", "team", "members", List.of("head")));
        Lazy<?> ops = admin(PUT_CLIENT, client("ops"));
        Lazy<?> granted = admin(GRANT, grant(IAC));
        Map<String, Object> pat = Map.of("name", "ci", "audience", List.of(IAC), "expires", EXPIRES);
        Lazy<?> issued = test -> test.done(test.overHttp("default", ISSUE, test.bob(), pat));
        Lazy<String> firstPat = test -> test.overHttp("default", "GET /tokens query", test.bob(), Map.of()).body()
                .get(0).get("id").asString();
        Lazy<String> firstGrant = test -> String.valueOf(test.overHttp("staff", "GET /admin/grants query", test.head(),
                Map.of()).body().get(0).get("id").asLong());
        Lazy<String> viewerToken = test -> test.token("default", VIEWER);
        Map<String, Object> signIn = Map.of("grant_type", "client_credentials");

        String device = "POST /oauth2/device_authorization form";
        Map<String, Object> request = Map.of("client_id", "chth-cli", "resource", "https://compute.example.org",
                "scope", "iac:read");
        List<Case> cases = new ArrayList<>(List.of(
                as(null, "device authorization", 200, "device.authorize", device, request),
                as(BOB, "no credentials accepted", 400, "device.authorize", device, request),
                as(null, "approved device", 200, "token", TOKEN, Map.of("client_id", "chth-cli",
                        "grant_type", "urn:ietf:params:oauth:grant-type:device_code",
                        "device_code", (Lazy<String>) ContractTest::approvedDevice)),
                as(null, "pending device", 400, "token", TOKEN, Map.of("client_id", "chth-cli",
                        "grant_type", "urn:ietf:params:oauth:grant-type:device_code",
                        "device_code", (Lazy<String>) test -> test.done(test.overHttp("default", device, null, request))
                        .body().get("device_code").asString())),
                as(basic("iac", "iac-secret"), "registered machine", 200, "browser.start", "POST /browser/start json",
                        Map.of("app", "compute", "path", "/iac/documents/dev/readme", "binding", "a".repeat(43))),
                as(VIEWER, "unmapped machine", 403, "browser.start", "POST /browser/start json",
                        Map.of("app", "compute", "path", "/iac", "binding", "a".repeat(43))),
                as(basic("iac-browser-compute", "no"), "public client", 401, "browser.complete",
                        "POST /browser/complete json", Map.of("state", "state", "code", "code", "binding", "binding")),
                as(BOB, "user password", 401, "browser.resolve", "POST /browser/resolve json",
                        Map.of("handle", "private")),
                asBob("user bearer", 401, "browser.resolve", "POST /browser/resolve json", Map.of("handle", "private")),
                as(null, "rotate device credential", 200, "token", TOKEN, Map.of("grant_type", "refresh_token",
                        "client_id", "chth-cli", "refresh_token", (Lazy<String>) ContractTest::fresh)),
                as(null, "invalid refresh", 400, "token", TOKEN, Map.of("grant_type", "refresh_token",
                        "client_id", "chth-cli", "refresh_token", "invalid")),
                as(null, "revoke device credential", 200, "revoke", REVOKE, Map.of("client_id", "chth-cli",
                        "token", (Lazy<String>) ContractTest::fresh)),
                as(BOB, "a user's password", 200, "token", TOKEN, signIn),
                as(VIEWER, "a client's secret", 200, "token", TOKEN, signIn),
                as(BOB, "ten seconds", 200, "token", TOKEN, Map.of("grant_type", "client_credentials",
                        "token_lifetime", "10")),
                as(VIEWER, "two lifetimes", 400, "token", TOKEN, Map.of("grant_type", "client_credentials",
                        "token_lifetime", List.of("10", "20"))),
                as(null, "a secret in the form", 200, "token", TOKEN, Map.of("grant_type", "client_credentials",
                        "client_id", "viewer", "client_secret", "viewer-secret")),
                as(BOB, "one scope and resource", 200, "token", TOKEN, Map.of("grant_type", "client_credentials",
                        "scope", "iac:read", "resource", IAC)),
                as(BOB, "two resources", 200, "token", TOKEN, Map.of("grant_type", "client_credentials",
                        "resource", List.of(IAM, IAC))),
                as(BOB, "two scope fields", 400, "token", TOKEN, Map.of("grant_type", "client_credentials",
                        "scope", List.of("iac:read", "iac:write"))),
                as(basic("iac", "iac-secret"), "for a user", 200, "token", TOKEN, Map.of("grant_type", EXCHANGE,
                        "subject_token_type", USERNAME, "subject_token", "bob")),
                as(basic("iac", "iac-secret"), "for an unknown user", 400, "token", TOKEN, Map.of("grant_type",
                        EXCHANGE, "subject_token_type", USERNAME, "subject_token", "nobody")),
                as(basic("bob", "wrong"), "a wrong password", 401, "token", TOKEN, signIn),
                as(basic("nobody", "x"), "an unknown user", 401, "token", TOKEN, signIn),
                as("Basic ???", "credentials that are not Base64", 400, "token", TOKEN, signIn),
                as("Bearer junk", "a bearer token", 401, "token", TOKEN, signIn),
                as(null, "no credentials", 401, "token", TOKEN, signIn),
                as(BOB, "a scope that is not granted", 400, "token", TOKEN, Map.of("grant_type",
                        "client_credentials", "scope", "nothing:at-all")),
                as(BOB, "a resource that is not granted", 400, "token", TOKEN, Map.of("grant_type",
                        "client_credentials", "resource", "https://elsewhere.example.org")),
                as(VIEWER, "no grant_type", 400, "token", TOKEN, Map.of()),
                as(BOB, "no grant_type, with a password", 401, "token", TOKEN, Map.of()),
                as(VIEWER, "an unknown grant_type", 400, "token", TOKEN, Map.of("grant_type", "password")),
                as(BOB, "an unknown field", 200, "token", TOKEN, Map.of("grant_type", "client_credentials",
                        "colour", "a&b=c d+é")),
                new Case("an unknown realm", 404, "nowhere", "token", TOKEN, test -> BOB, signIn, test -> null),
                new Case("a directory that is unavailable", 503, "flaky", "token", TOKEN,
                        test -> basic("dora", "dorapass"), signIn, ContractTest::directoryDown),

                as(VIEWER, "an access token", 200, "introspect", INTROSPECT, Map.of("token", viewerToken)),
                as(VIEWER, "no such token", 200, "introspect", INTROSPECT, Map.of("token", "junk")),
                as(VIEWER, "no token", 400, "introspect", INTROSPECT, Map.of()),
                as(null, "no credentials", 401, "introspect", INTROSPECT, Map.of("token", "junk")),

                as(VIEWER, "no such token", 200, "revoke", REVOKE, Map.of("token", "junk")),
                as(VIEWER, "an access token", 400, "revoke", REVOKE, Map.of("token", viewerToken)),

                asBob("the caller", 200, "userinfo", "GET /userinfo query", Map.of()),
                as(null, "no token", 401, "userinfo", "GET /userinfo query", Map.of()),
                asBob("the caller's", 200, "groups", GROUPS, Map.of()),
                asBob("the caller's, by name", 200, "groups", GROUPS, Map.of("subject", "BOB")),
                asBob("someone else's without the scope", 403, "groups", GROUPS, Map.of("subject", "ben")),
                asBob("two subjects", 400, "groups", GROUPS, Map.of("subject", List.of("bob", "ben"))),
                asBob("an unknown parameter", 200, "groups", GROUPS, Map.of("colour", "a&b=c d+é")),
                new Case("a user's, for a service", 200, "default", "groups", GROUPS,
                        test -> test.bearer("default", basic("iac", "iac-secret")), Map.of("subject", "ben"),
                        test -> null),
                as(null, "no token", 401, "groups", GROUPS, Map.of()),
                as(BOB, "a password in place of a token", 401, "groups", GROUPS, Map.of()),
                as("Bearer junk", "a token that is not one", 401, "groups", GROUPS, Map.of()),
                new Case("an expired token", 401, "default", "groups", GROUPS, ContractTest::expired, Map.of(),
                        test -> null),
                new Case("another realm's token", 401, "default", "groups", GROUPS,
                        test -> test.bearer("partners", basic("bob", "partnerpass")), Map.of(), test -> null),

                asBob("without the scope", 403, "directory", "GET /directory query", Map.of()),
                as(null, "no token", 401, "directory", "GET /directory query", Map.of()),
                asBob("without the scope", 403, "identities", "GET /identities query", Map.of("subject", "bob")),
                as(null, "no token", 401, "identities", "GET /identities query", Map.of("subject", "bob")),

                as(null, "the realm's keys", 200, "jwks", "GET /oauth2/jwks query", Map.of()),
                as(null, "the realm", 200, "discovery", "GET /.well-known/openid-configuration query", Map.of()),
                new Case("an unknown realm", 404, "nowhere", "discovery",
                        "GET /.well-known/openid-configuration query", test -> null, Map.of(), test -> null),

                asBob("the caller's", 200, "tokens.list", "GET /tokens query", Map.of()).after(issued),
                asBob("a name and an audience", 201, "tokens.issue", ISSUE, pat),
                asBob("a name with a space and other letters", 201, "tokens.issue", ISSUE,
                        Map.of("name", "Zoë's 日本 token", "audience", List.of(IAC), "expires", EXPIRES)),
                asBob("a field of the wrong type", 400, "tokens.issue", ISSUE, Map.of("name", List.of("ci"))),
                asBob("an unknown field", 400, "tokens.issue", ISSUE, Map.of("name", "ci", "group", List.of("x"))),
                asBob("nothing", 400, "tokens.issue", ISSUE, Map.of()),
                asBob("a scope held only through a group outside the limit", 403, "tokens.issue", ISSUE,
                        Map.of("name", "ci", "audience", List.of(IAM), "scope", List.of("iam:admin"), "groups",
                                List.of("DG-Users"))),
                asBob("scopes left out, with a group limit", 201, "tokens.issue", ISSUE, Map.of("name", "ci",
                        "audience", List.of(IAM), "groups", List.of("DG-Users"), "expires", EXPIRES)),
                new Case("one that outlives the PAT that makes it", 403, "default", "tokens.issue", ISSUE,
                        test -> test.pat(List.of()), Map.of("name", "ci", "audience", List.of(IAM), "expires",
                        EXPIRES + 1), test -> null),
                as(null, "no token", 401, "tokens.issue", ISSUE, pat),
                asBob("one of the caller's", 204, "tokens.revoke", "DELETE /tokens/{id} query",
                        Map.of("id", firstPat)).after(issued),
                asBob("no such token", 404, "tokens.revoke", "DELETE /tokens/{id} query", Map.of("id", "none")),

                asBob("by user", 200, "admin.tokens.list", "GET /admin/tokens query", Map.of("user", "BOB"))
                        .after(issued),
                staff("no user", 400, "admin.tokens.list", "GET /admin/tokens query", Map.of()),
                asBob("by id", 204, "admin.tokens.revoke", "DELETE /admin/tokens/{id} query",
                        Map.of("id", firstPat)).after(issued),
                staff("no such token", 404, "admin.tokens.revoke", "DELETE /admin/tokens/{id} query",
                        Map.of("id", "none")),

                staff("all", 200, "admin.users.list", "GET /admin/users query", Map.of()).after(carol),
                staff("one", 200, "admin.users.get", "GET /admin/users/{username} query",
                        Map.of("username", "CAROL")).after(carol),
                staff("none", 404, "admin.users.get", "GET /admin/users/{username} query",
                        Map.of("username", "carol")),
                new Case("a PAT limited to other groups than the one that administers", 403, "default",
                        "admin.users.list", "GET /admin/users query", test -> test.pat(List.of("DG-Users")), Map.of(),
                        test -> null),
                new Case("a PAT limited to the group that administers", 200, "default", "admin.users.list",
                        "GET /admin/users query", test -> test.pat(List.of("file-admins")), Map.of(), test -> null),
                new Case("no scope", 403, "default", "admin.users.list", "GET /admin/users query",
                        test -> test.bearer("default", VIEWER), Map.of(), test -> null),
                staff("new", 201, "admin.users.put", PUT_USER, Map.of("username", "dave", "password", "long enough",
                        "email", "d@example.org", "serviceAccount", true)),
                staff("replaced", 200, "admin.users.put", PUT_USER, Map.of("username", "carol", "displayName",
                        "Carol Díaz")).after(carol),
                staff("a misspelt field", 400, "admin.users.put", PUT_USER, Map.of("username", "dave", "mail", "x")),
                staff("a field of the wrong type", 400, "admin.users.put", PUT_USER,
                        Map.of("username", "dave", "serviceAccount", "yes")),
                staff("gone", 204, "admin.users.delete", "DELETE /admin/users/{username} query",
                        Map.of("username", "carol")).after(carol),

                staff("all", 200, "admin.groups.list", "GET /admin/groups query", Map.of()).after(team),
                staff("one", 200, "admin.groups.get", "GET /admin/groups/{name} query", Map.of("name", "team"))
                        .after(team),
                staff("new", 201, "admin.groups.put", PUT_GROUP, Map.of("name", "team", "members", List.of("head"))),
                staff("gone", 204, "admin.groups.delete", "DELETE /admin/groups/{name} query",
                        Map.of("name", "team")).after(team),

                staff("all", 200, "admin.grants.list", "GET /admin/grants query", Map.of()).after(granted),
                staff("new", 201, "admin.grants.create", GRANT, grant(IAC)),
                staff("made before", 409, "admin.grants.create", GRANT, grant(IAC)).after(granted),
                staff("no audience", 400, "admin.grants.create", GRANT,
                        Map.of("user", "head", "scopes", List.of("iac:read"))),
                staff("gone", 204, "admin.grants.delete", "DELETE /admin/grants/{id} query",
                        Map.of("id", firstGrant)).after(granted),
                staff("an ID that is not a number", 404, "admin.grants.delete", "DELETE /admin/grants/{id} query",
                        Map.of("id", "first")),

                staff("all", 200, "admin.clients.list", "GET /admin/clients query", Map.of()).after(ops),
                staff("one", 200, "admin.clients.get", "GET /admin/clients/{clientId} query",
                        Map.of("clientId", "ops")).after(ops),
                staff("new", 201, "admin.clients.put", PUT_CLIENT, client("ops")),
                staff("one the settings hold", 409, "admin.clients.put", PUT_CLIENT, client("viewer")),
                staff("gone", 204, "admin.clients.delete", "DELETE /admin/clients/{clientId} query",
                        Map.of("clientId", "ops")).after(ops),
                staff("replaced", 200, "admin.clients.secret", "POST /admin/clients/{clientId}/secret query",
                        Map.of("clientId", "ops")).after(ops),

                staff("replaced", 204, "admin.keys.rotate", "POST /admin/keys/rotate query", Map.of())));
        cases.add(staff("5,000 members", 201, "admin.groups.put", PUT_GROUP,
                Map.of("name", "team", "members", members("first.last@subsidiary.example.org "))));
        // Written as escapes, these would take more than a request may have.
        cases.add(staff("5,000 members with other letters", 201, "admin.groups.put", PUT_GROUP,
                Map.of("name", "team", "members", members("日本".repeat(20)))));
        cases.add(staff("a body over 1 MiB", 400, "admin.groups.put", PUT_GROUP,
                Map.of("name", "team", "members", members("x".repeat(240)))));
        cases.add(asBob("a body over 1 MiB", 400, "tokens.issue", ISSUE,
                Map.of("name", "x".repeat(1 << 20), "audience", List.of(IAC))));
        cases.add(as(null, "a body over 1 MiB, and no token", 400, "tokens.issue", ISSUE,
                Map.of("name", "x".repeat(1 << 20), "audience", List.of(IAC))));
        cases.add(as(BOB, "a form over 1 MiB", 400, "token", TOKEN,
                Map.of("grant_type", "client_credentials", "colour", "x".repeat(1 << 20))));
        for (String name : List.of("Ann Lee", "Zoë", "日本 太郎", "a+b", "who?", "c#", "a&b=c", "100,5$!*'()@", "😀")) {
            Map<String, Object> fields = Map.of("name", name, "members", List.of(name));
            cases.add(staff("named " + name, 201, "admin.groups.put", PUT_GROUP, fields));
            cases.add(staff("named " + name, 200, "admin.groups.get", "GET /admin/groups/{name} query",
                    Map.of("name", name)).after(admin(PUT_GROUP, fields)));
            cases.add(staff("named " + name, 204, "admin.groups.delete", "DELETE /admin/groups/{name} query",
                    Map.of("name", name)).after(admin(PUT_GROUP, fields)));
        }
        return cases;
    }

    @ParameterizedTest
    @MethodSource("cases")
    void httpAndBusAgree(Case c) throws Exception {
        if (c.status() >= 500) {
            try (CapturedLog failures = CapturedLog.ofFailures()) {
                compare(c);
                assertFalse(failures.all().isEmpty());
            }
        } else {
            compare(c);
        }
    }

    private void compare(Case c) throws Exception {
        Reply overHttp = run(c, (credentials, fields) -> overHttp(c.realm(), c.http(), credentials, fields));
        Reply overBus = run(c, (credentials, fields) -> bus.call(c.realm(), c.operation(), credentials, fields));

        assertEquals(c.status(), overHttp.status(), "HTTP status");
        assertEquals(c.status(), overBus.status(), "Bus status");
        assertEquals(comparable(overHttp.body()), comparable(overBus.body()));
        if (c.status() >= 400) {
            assertEquals(Set.of("error", "error_description"), Set.copyOf(overBus.body().propertyNames()));
        }
        if (c.status() == 204) {
            assertNull(overBus.body());
        }
    }

    @Test
    void groupsDistinguishAMissingUserFromAMissingRealm() throws Exception {
        String service = bearer("default", basic("iac", "iac-secret"));
        Map<String, Object> fields = Map.of("subject", "nobody");
        for (String realm : List.of("default", "nowhere")) {
            String error = realm.equals("default") ? "user_not_found" : "not_found";
            for (Reply reply : List.of(overHttp(realm, GROUPS, service, fields),
                    bus.call(realm, "groups", service, fields))) {
                assertEquals(404, reply.status());
                assertEquals(error, reply.body().get("error").asString());
            }
        }
    }

    @Test
    void aBodyThatDoesNotSayItsLengthIsLimitedToo() throws Exception {
        String head = head();
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (int length : new int[]{1 << 20, (1 << 20) + 1}) {
                byte[] body = ("{\"members\":[]}" + " ".repeat(length - 14)).getBytes(StandardCharsets.UTF_8);
                HttpResponse<String> reply = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                                + "/realms/staff/admin/groups/team")).header(HttpHeaders.AUTHORIZATION, head)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .PUT(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))).build(),
                        BodyHandlers.ofString());
                assertEquals(length > 1 << 20 ? 400 : 201, reply.statusCode(), reply.body());
                assertEquals(length > 1 << 20, reply.body().contains("1 MiB"), reply.body());
            }
        }
    }

    /** Over HTTP the firewall leaves these to the server's own error page, so only the status is the same. */
    @ParameterizedTest
    @ValueSource(strings = {"a;b", "a/b", "a\\b", "a%b", "..", ".", "a\nb", "a\u0000b", "a b"})
    void namesTheFirewallRefusesAreRefusedOnBoth(String name) throws Exception {
        String head = head();
        for (String http : List.of("GET /admin/groups/{name} query", PUT_GROUP, "DELETE /admin/groups/{name} query")) {
            assertEquals(400, overHttp("staff", http, head, Map.of("name", name)).status());
        }
        for (String operation : List.of("admin.groups.get", "admin.groups.put", "admin.groups.delete")) {
            Reply reply = bus.call("staff", operation, head, Map.of("name", name));
            assertEquals(400, reply.status());
            assertEquals("invalid_request", reply.body().get("error").asString());
        }
    }

    @Test
    void everyOperationHasACase() {
        assertFalse(Arrays.stream(RealmOperation.values()).anyMatch(op -> op.path.equals("/device")));
        assertEquals(Arrays.stream(RealmOperation.values()).map(operation -> operation.operation)
                .collect(Collectors.toSet()), cases().stream().map(Case::operation).collect(Collectors.toSet()));
    }

    /** Reads the list the running chain checks requests against, so nothing can be offered over HTTP only. */
    @Test
    void everyEndpointHasAnOperation() {
        Object filter = chain.getFilters().stream()
                .filter(candidate -> candidate.getClass().getSimpleName().equals("RealmContextFilter")).findFirst()
                .orElseThrow();
        List<?> endpoints = (List<?>) ReflectionTestUtils.getField(filter, "endpoints");
        assertEquals(RealmOperation.values().length, endpoints.size(), endpoints::toString);
        for (Object endpoint : endpoints) {
            assertEquals(1, Stream.of(RealmOperation.values()).filter(operation -> ((RequestMatcher) endpoint)
                    .matches(InMemoryRequest.of("/realms", "default", operation, null, example(operation), null)))
                    .count(), endpoint::toString);
        }
    }

    private static ObjectNode example(RealmOperation operation) {
        ObjectNode fields = new ObjectMapper().createObjectNode();
        for (String name : List.of("username", "name", "id", "clientId")) {
            if (operation.path.contains("{" + name + "}")) {
                fields.put(name, "x");
            }
        }
        return fields;
    }

    private interface Call {
        Reply send(String credentials, Map<String, Object> fields) throws Exception;
    }

    private Reply run(Case c, Call call) throws Exception {
        clean();
        c.before().of(this);
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Map.Entry<String, Object> field : c.fields().entrySet()) {
            fields.put(field.getKey(), field.getValue() instanceof Lazy<?> lazy ? lazy.of(this) : field.getValue());
        }
        return call.send(c.credentials().of(this), fields);
    }

    /** Replaces what differs each time. A reply without one of these fields still differs from one with it. */
    private static JsonNode comparable(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.propertyNames().stream().toList().forEach(name -> {
                if (VARYING.contains(name)) {
                    assertTrue(object.get(name).isValueNode() && !object.get(name).isNull(), name);
                    object.put(name, "*");
                } else {
                    comparable(object.get(name));
                }
            });
        } else if (node != null && node.isArray()) {
            node.forEach(ContractTest::comparable);
        }
        return node;
    }

    private Reply overHttp(String realm, String description, String credentials, Map<String, Object> fields) {
        String[] parts = description.split(" ");
        Map<String, Object> path = new LinkedHashMap<>(Map.of("realm", realm));
        Map<String, Object> rest = new LinkedHashMap<>();
        fields.forEach((name, value) -> (parts[1].contains("{" + name + "}") ? path : rest).put(name, value));
        MultiValueMap<String, String> parameters = new LinkedMultiValueMap<>();
        if (!parts[2].equals("json")) {
            rest.forEach((name, value) -> (value instanceof List<?> several ? several : List.of(value))
                    .forEach(each -> parameters.add(name, (String) each)));
        }
        RestClient.RequestBodySpec request = http.method(HttpMethod.valueOf(parts[0])).uri(uri -> {
            uri.path("/realms/{realm}" + parts[1]);
            if (parts[2].equals("query")) {
                parameters.forEach((name, values) -> {
                    for (int i = 0; i < values.size(); i++) {
                        path.put(name + i, values.get(i));
                        uri.queryParam(name, "{" + name + i + "}");
                    }
                });
            }
            return uri.build(path);
        });
        if (credentials != null) {
            request.header(HttpHeaders.AUTHORIZATION, credentials);
        }
        if (parts[2].equals("json")) {
            request.contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsBytes(rest));
        } else if (parts[2].equals("form")) {
            request.contentType(MediaType.APPLICATION_FORM_URLENCODED).body(parameters);
        }
        return request.exchange((sent, response) -> {
            String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean isJson = body.startsWith("{") || body.startsWith("[");
            return new Reply(response.getStatusCode().value(), isJson ? json.readTree(body) : null);
        });
    }

    private Reply done(Reply reply) {
        assertTrue(reply.status() < 300, () -> reply.status() + " " + reply.body());
        return reply;
    }

    private String token(String realm, String credentials) {
        return done(overHttp(realm, TOKEN, credentials, Map.of("grant_type", "client_credentials"))).body()
                .get("access_token").asString();
    }

    private String bearer(String realm, String credentials) {
        return "Bearer " + token(realm, credentials);
    }

    private String bob() {
        return bearer("default", BOB);
    }

    /** A PAT of bob's for IAM, limited to these groups. */
    private String pat(List<String> groups) {
        return "Bearer " + done(overHttp("default", ISSUE, bob(), Map.of("name", "limited", "audience", List.of(IAM),
                "groups", groups, "expires", EXPIRES))).body().get("token").asString();
    }

    private String head() {
        return bearer("staff", basic("head", "filepass"));
    }

    private Void directoryDown() {
        switchable.available(false);
        return null;
    }

    private String expired() throws Exception {
        Realm realm = realms.find("default").orElseThrow();
        JWK key = keys.signingKey(realm);
        Instant from = Instant.now().minusSeconds(600);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                new JWTClaimsSet.Builder().issuer(realm.issuer()).subject("bob").claim("azp", "bob").audience(IAC)
                        .issueTime(Date.from(from)).expirationTime(Date.from(from.plusSeconds(60))).build());
        jwt.sign(new RSASSASigner(key.toRSAKey()));
        return "Bearer " + jwt.serialize();
    }
}
