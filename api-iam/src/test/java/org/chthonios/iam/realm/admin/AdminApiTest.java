package org.chthonios.iam.realm.admin;

import ch.qos.logback.classic.Level;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.ShippedGrants;
import org.chthonios.iam.realm.access.ApplicationCatalog;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.chthonios.iam.realm.oauth.InteractiveClients;
import org.chthonios.iam.realm.oauth.OAuthCalls;
import org.chthonios.iam.realm.oauth.OAuthCalls.Reply;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.UriUtils;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.IAM_DIGEST_ITERATIONS;
import static org.chthonios.core.conf.Properties.IAM_DIGEST_SALT;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAM;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class AdminApiTest {

    private static final String ADMIN = "/realms/{realm}/admin";
    private static final String PASSWORD = "correct horse";
    private static final int CALLERS = 4;
    private static final List<String> TABLES = List.of("realm_users", "realm_groups", "realm_group_members",
            "realm_grants", "realm_grant_scopes", "realm_clients", "realm_client_access", "tokens", "token_audience",
            "token_roles", "token_scopes");

    /** Every operation, with a body it accepts. */
    private static final List<Operation> OPERATIONS = List.of(
            new Operation("GET", "/tokens", null),
            new Operation("DELETE", "/tokens/{id}", null),
            new Operation("GET", "/users", null),
            new Operation("GET", "/users/{username}", null),
            new Operation("PUT", "/users/{username}", "{}"),
            new Operation("DELETE", "/users/{username}", null),
            new Operation("GET", "/groups", null),
            new Operation("GET", "/groups/{name}", null),
            new Operation("PUT", "/groups/{name}", "{\"members\":[]}"),
            new Operation("DELETE", "/groups/{name}", null),
            new Operation("GET", "/grants", null),
            new Operation("POST", "/grants", "{\"user\":\"x\",\"audience\":\"a\",\"scopes\":[]}"),
            new Operation("DELETE", "/grants/{id}", null),
            new Operation("GET", "/clients", null),
            new Operation("GET", "/clients/{clientId}", null),
            new Operation("PUT", "/clients/{clientId}", "{\"audiences\":[],\"scopes\":[]}"),
            new Operation("DELETE", "/clients/{clientId}", null),
            new Operation("POST", "/clients/{clientId}/secret", null),
            new Operation("POST", "/keys/rotate", null));

    private record Operation(String method, String path, String body) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private EncryptionService encryption;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate jdbc;
    @Value(IAM_DIGEST_SALT)
    private String salt;
    @Value(IAM_DIGEST_ITERATIONS)
    private int iterations;
    private OAuthCalls calls;
    private String head;

    @BeforeEach
    void setUp() throws Exception {
        calls = new OAuthCalls(mvc, json);
        clean();
        head = calls.token("staff", "head", "filepass", "resource", IAM).token();
    }

    // Other test classes share this database.
    @AfterEach
    void clean() {
        TABLES.forEach(table -> jdbc.update("delete from " + table));
    }

    private static List<Operation> operations() {
        return OPERATIONS;
    }

    private MockHttpServletRequestBuilder to(String method, String realm, String path, String token, Object body)
            throws Exception {
        MockHttpServletRequestBuilder request = request(HttpMethod.valueOf(method),
                URI.create("/realms/" + realm + "/admin" + path));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (body != null) {
            request.contentType("application/json")
                    .content(body instanceof String text ? text : json.writeValueAsString(body));
        }
        return request;
    }

    private Reply send(String method, String path, Object body) throws Exception {
        return calls.send(to(method, "staff", path, head, body));
    }

    private Reply fetch(String path) throws Exception {
        return send("GET", path, null);
    }

    private Map<String, Object> ok(int status, Reply reply) {
        assertEquals(status, reply.status(), () -> reply.body().toString());
        assertTrue(reply.header(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        return reply.body();
    }

    private List<Map<String, Object>> list(String path) throws Exception {
        MockHttpServletResponse response = mvc.perform(to("GET", "staff", path, head, null)).andReturn().getResponse();
        String content = response.getContentAsString(StandardCharsets.UTF_8);
        assertEquals(200, response.getStatus(), content);
        assertTrue(response.getHeader(HttpHeaders.CACHE_CONTROL).contains("no-store"));
        return json.readValue(content, new TypeReference<>() {
        });
    }

    private static String user(String name) {
        return "/users/" + segment(name);
    }

    private static String group(String name) {
        return "/groups/" + segment(name);
    }

    private static String client(String id) {
        return "/clients/" + segment(id);
    }

    private static String segment(String name) {
        return UriUtils.encode(name, StandardCharsets.UTF_8);
    }

    private void addUser(String name) throws Exception {
        ok(201, send("PUT", user(name), Map.of("password", PASSWORD)));
    }

    private Object grant(String kind, String name, String audience, String... scopes) throws Exception {
        return ok(201, send("POST", "/grants", Map.of(kind, name, "audience", audience, "scopes", scopes))).get("id");
    }

    private String secret(String id, List<String> audiences, List<String> scopes, boolean actsForUsers)
            throws Exception {
        return (String) ok(201, send("PUT", client(id), Map.of("audiences", audiences, "scopes", scopes,
                "actsForUsers", actsForUsers))).get("secret");
    }

    private Set<String> scopes(Reply token) {
        token.token();
        return Set.of(((String) token.body().get("scope")).split(" "));
    }

    private Object groups(String realm, String token) throws Exception {
        Reply reply = calls.asBearer("/realms/" + realm + "/groups", token);
        assertEquals(200, reply.status(), () -> reply.body().toString());
        return reply.body().get("groups");
    }

    private String pat(String token, String audience) throws Exception {
        Reply reply = calls.send(request(HttpMethod.POST, "/realms/staff/tokens")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token).contentType("application/json")
                .content(json.writeValueAsString(Map.of("name", "ci", "audience", List.of(audience)))));
        return (String) ok(201, reply).get("token");
    }

    /** Inserts a row exactly as the old code does, and returns the token. */
    private String oldPat(String subject) throws Exception {
        String token = "pat-" + UUID.randomUUID();
        String id = UUID.randomUUID().toString();
        jdbc.update("insert into tokens (id, subject, name, digest, expires, revoked) values (?,?,?,?,?,?)", id,
                subject, "old", encryption.digest(salt, iterations, null, token),
                System.currentTimeMillis() + 600_000, false);
        jdbc.update("insert into token_audience (id, url) values (?,?)", id, IAM);
        return token;
    }

    private boolean revoked(String token) throws Exception {
        return jdbc.queryForObject("select revoked from tokens where digest = ?", Boolean.class,
                encryption.digest(salt, iterations, null, token));
    }

    /** Sends the same request from several threads at once and returns the statuses in order. */
    private List<Integer> race(Callable<Reply> request) throws Exception {
        CyclicBarrier start = new CyclicBarrier(CALLERS);
        ExecutorService threads = Executors.newFixedThreadPool(CALLERS);
        try {
            List<Future<Integer>> replies = IntStream.range(0, CALLERS).mapToObj(i -> threads.submit(() -> {
                start.await(30, TimeUnit.SECONDS);
                return request.call().status();
            })).toList();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> reply : replies) {
                statuses.add(reply.get(60, TimeUnit.SECONDS));
            }
            return statuses.stream().sorted().toList();
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void rejectsMisplacedScopes() throws Exception {
        send("POST", "/grants", Map.of("user", "head", "audience", IAC, "scopes", List.of("iam:admin")))
                .refused(400, "invalid_request");
        send("PUT", client("app"), Map.of("audiences", List.of(IAM), "scopes", List.of("iac:read")))
                .refused(400, "invalid_request");
    }

    @Test
    void theListOfOperationsIsComplete() {
        Set<String> mapped = mappings.getHandlerMethods().keySet().stream()
                .flatMap(info -> info.getPatternValues().stream().filter(path -> path.contains(ADMIN))
                        .flatMap(path -> info.getMethodsCondition().getMethods().isEmpty() ? Stream.of("ANY " + path)
                                : info.getMethodsCondition().getMethods().stream().map(method -> method + " " + path)))
                .collect(Collectors.toSet());
        assertEquals(OPERATIONS.stream().map(o -> o.method() + " " + ADMIN + o.path()).collect(Collectors.toSet()),
                mapped);
    }

    @ParameterizedTest
    @MethodSource("operations")
    void everyOperationNeedsTheAdminScope(Operation operation) throws Exception {
        String path = operation.path().replaceAll("\\{\\w+}", "1");
        String noScope = calls.token("staff", "head", "filepass", "scope", "iam:tokens").token();
        String otherAudience = calls.token("staff", "head", "filepass", "resource", IAC).token();
        for (String token : List.of(noScope, otherAudience)) {
            calls.send(to(operation.method(), "staff", path, token, operation.body()))
                    .refused(403, "insufficient_scope");
        }
        calls.send(to(operation.method(), "staff", path, null, operation.body())).refused(401, "invalid_token");
        calls.send(to(operation.method(), "staff", path, "junk", operation.body())).refused(401, "invalid_token");

        String secret = secret("helper", List.of(IAM), List.of("iam:admin"), true);
        String acting = calls.form("/realms/staff/oauth2/token", basic("helper", secret), "grant_type",
                "urn:ietf:params:oauth:grant-type:token-exchange", "subject_token_type",
                "urn:chthonios:params:oauth:token-type:username", "subject_token", "head").token();
        calls.send(to(operation.method(), "staff", path, acting, operation.body())).refused(403, "access_denied");
    }

    @Test
    void clientsAndPersonalAccessTokensMayAdminister() throws Exception {
        String secret = secret("ops", List.of(IAM), List.of("iam:admin"), false);
        String token = calls.token("staff", "ops", secret).token();
        assertEquals(201, calls.send(to("PUT", "staff", user("carol"), token, Map.of())).status());
        assertEquals(204, calls.send(to("DELETE", "staff", user("carol"), pat(head, IAM), null)).status());
    }

    @Test
    void aNewUserCanSignInAndGetsTheirGrants() throws Exception {
        Map<String, Object> carol = Map.of("username", "Carol", "serviceAccount", true, "displayName", "Carol Díaz",
                "email", "carol@example.org");
        Map<String, Object> request = new HashMap<>(carol);
        request.remove("username");
        request.put("password", PASSWORD);
        assertEquals(carol, ok(201, send("PUT", user("Carol"), request)));
        calls.token("staff", "carol", PASSWORD).refused(400, "invalid_scope");

        grant("user", "CAROL", IAM, "iam:tokens");
        grant("group", "system:authenticated", IAC, "iac:read");
        Reply token = calls.token("staff", "carol", PASSWORD);
        assertEquals(Set.of("iam:tokens", "iac:read"), scopes(token));
        assertEquals("Carol", OAuthCalls.claims(token.token()).get("sub"));
        assertEquals(Set.of(IAM, IAC), Set.copyOf(OAuthCalls.audience(token.token())));

        assertEquals(carol, ok(200, fetch(user("cAROL"))));
        assertEquals(List.of(carol), list("/users"));
    }

    @Test
    void replacingAUserKeepsTheirNameAndTheirPasswordUnlessOneIsGiven() throws Exception {
        addUser("Carol");
        grant("user", "carol", IAM, "iam:tokens");
        assertEquals(Map.of("username", "Carol", "serviceAccount", false, "email", "c@example.org"),
                ok(200, send("PUT", user("CAROL"), Map.of("email", "c@example.org"))));
        calls.token("staff", "carol", PASSWORD).token();

        ok(200, send("PUT", user("carol"), Map.of("password", "another")));
        calls.token("staff", "carol", PASSWORD).refused(401, "invalid_client");
        calls.token("staff", "carol", "another").token();
        assertEquals(Map.of("username", "Carol", "serviceAccount", false), ok(200, fetch(user("carol"))));
    }

    @Test
    void aUserWithoutAPasswordCannotUseOne() throws Exception {
        ok(201, send("PUT", user("carol"), "{\"password\":null}"));
        grant("user", "carol", IAM, "iam:tokens");
        for (String password : List.of("", "null", PASSWORD)) {
            calls.token("staff", "carol", password).refused(401, "invalid_client");
        }
    }

    @Test
    void changingMembersTakesEffectAtOnce() throws Exception {
        addUser("carol");
        grant("user", "carol", IAM, "iam:tokens");
        grant("group", "team", IAC, "iac:read");
        String token = calls.token("staff", "carol", PASSWORD).token();
        assertEquals(List.of(), groups("staff", token));

        // Members may come from any source, and are kept in lower case.
        assertEquals(Map.of("name", "team", "members", List.of("carol", "head")),
                ok(201, send("PUT", group("team"), Map.of("members", List.of("head", "Carol")))));
        assertEquals(List.of("team"), groups("staff", token));
        assertEquals(List.of("file-staff", "team"), groups("staff", head));
        assertEquals(Set.of("iam:tokens", "iac:read"), scopes(calls.token("staff", "carol", PASSWORD)));

        assertEquals(Map.of("name", "team", "members", List.of("head")),
                ok(200, send("PUT", group("team"), Map.of("members", List.of("head")))));
        assertEquals(List.of(), groups("staff", token));
        assertEquals(Set.of("iam:tokens"), scopes(calls.token("staff", "carol", PASSWORD)));
        assertEquals(List.of(Map.of("name", "team", "members", List.of("head"))), list("/groups"));
        assertEquals(Map.of("name", "team", "members", List.of("head")), ok(200, fetch(group("team"))));
    }

    @Test
    void deletingAGroupLeavesNothingForALaterOne() throws Exception {
        addUser("carol");
        ok(201, send("PUT", group("team"), Map.of("members", List.of("carol"))));
        ok(201, send("PUT", group("other"), Map.of("members", List.of("carol"))));
        grant("group", "team", IAC, "iac:read", "iac:write");
        Object kept = grant("group", "other", IAM, "iam:tokens");
        grant("user", "team", IAC, "iac:read");
        ok(204, send("DELETE", group("team"), null));
        assertEquals(List.of("other"), groups("staff", calls.token("staff", "carol", PASSWORD).token()));
        fetch(group("team")).refused(404, "not_found");
        send("DELETE", group("team"), null).refused(404, "not_found");

        assertEquals(List.of(), ok(201, send("PUT", group("team"), Map.of("members", List.of()))).get("members"));
        ok(200, send("PUT", group("team"), Map.of("members", List.of("carol"))));
        assertEquals(Set.of("iam:tokens"), scopes(calls.token("staff", "carol", PASSWORD)));
        // A user may have the same name as a group.
        assertEquals(List.of("other", "team"), list("/grants").stream()
                .map(grant -> grant.getOrDefault("user", grant.get("group"))).sorted().toList());
        assertEquals(kept, list("/grants").getFirst().get("id"));
        assertEquals(2, jdbc.queryForObject("select count(*) from realm_grant_scopes", Integer.class));
    }

    @Test
    void grantsAreListedAndDeleted() throws Exception {
        Object id = grant("user", "Bob", IAC, "iac:write", "iac:read");
        Map<String, Object> bobs = Map.of("id", id, "user", "bob", "audience", IAC, "scopes",
                List.of("iac:read", "iac:write"));
        Object none = grant("group", "system:authenticated", IAC);
        assertEquals(List.of(bobs, Map.of("id", none, "group", "system:authenticated", "audience", IAC, "scopes",
                List.of())), list("/grants"));
        ok(204, send("DELETE", "/grants/" + none, null));
        assertEquals(List.of(bobs), list("/grants"));
        ok(204, send("DELETE", "/grants/" + id, null));
        assertEquals(0, jdbc.queryForObject("select count(*) from realm_grant_scopes", Integer.class));
        for (Object missing : List.of(id, "abc", "-1", "99999999999999999999")) {
            send("DELETE", "/grants/" + missing, null).refused(404, "not_found");
        }
    }

    @Test
    void aGrantThatExistsIsAConflict() throws Exception {
        grant("user", "bob", IAC, "iac:read");
        send("POST", "/grants", Map.of("user", "BOB", "audience", IAC, "scopes", List.of("iac:write")))
                .refused(409, "already_exists");
        grant("group", "bob", IAC, "iac:read");
        grant("user", "bob", IAM, "iam:tokens");
        assertEquals(3, list("/grants").size());
    }

    @Test
    void neverReturnsAPasswordOrHash() throws Exception {
        List<Reply> replies = new ArrayList<>(List.of(
                send("PUT", user("carol"), Map.of("password", PASSWORD)),
                send("PUT", user("carol"), Map.of("password", PASSWORD)),
                fetch(user("carol"))));
        String secret = secret("app", List.of(IAC), List.of("iac:read"), false);
        replies.addAll(List.of(send("PUT", client("app"), Map.of("audiences", List.of(), "scopes", List.of())),
                fetch(client("app"))));
        List<String> texts = new ArrayList<>(List.of(list("/users").toString(), list("/clients").toString()));
        replies.forEach(reply -> texts.add(reply.body().toString()));
        for (String text : texts) {
            for (String hidden : List.of(PASSWORD, secret, "password", "secret", "hash", "bcrypt", "$2")) {
                assertFalse(text.contains(hidden), text);
            }
        }
        String stored = jdbc.queryForObject("select secret_hash from realm_clients", String.class);
        assertTrue(stored.startsWith("{bcrypt}$2"), stored);
        assertTrue(jdbc.queryForObject("select password_hash from realm_users", String.class)
                .startsWith("{bcrypt}$2"));
    }

    @Test
    void aClientSecretIsShownOnceAndCanBeReplaced() throws Exception {
        Map<String, Object> made = ok(201, send("PUT", client("App"), Map.of("audiences", List.of(IAC), "scopes",
                List.of("iac:write", "iac:read"))));
        String secret = (String) made.get("secret");
        assertTrue(secret.matches("[A-Za-z0-9_-]{43}"));
        Map<String, Object> shown = Map.of("clientId", "App", "audiences", List.of(IAC), "scopes",
                List.of("iac:read", "iac:write"), "actsForUsers", false);
        Map<String, Object> withSecret = new HashMap<>(shown);
        withSecret.put("secret", secret);
        assertEquals(withSecret, made);
        assertEquals(shown, ok(200, fetch(client("App"))));
        assertEquals(List.of(shown), list("/clients"));
        fetch(client("app")).refused(404, "not_found");
        assertEquals(Set.of("iac:read", "iac:write"), scopes(calls.token("staff", "App", secret)));

        assertEquals(Map.of("clientId", "App", "audiences", List.of(IAC), "scopes", List.of("iac:read"),
                "actsForUsers", true), ok(200, send("PUT", client("App"), Map.of("audiences", List.of(IAC), "scopes",
                List.of("iac:read"), "actsForUsers", true))));
        assertEquals(Set.of("iac:read"), scopes(calls.token("staff", "App", secret)));

        Map<String, Object> replaced = ok(200, send("POST", client("App") + "/secret", null));
        assertEquals(Set.of("clientId", "secret"), replaced.keySet());
        String next = (String) replaced.get("secret");
        assertNotEquals(secret, next);
        calls.token("staff", "App", secret).refused(401, "invalid_client");
        calls.token("staff", "App", next).token();

        ok(204, send("DELETE", client("App"), null));
        calls.token("staff", "App", next).refused(401, "invalid_client");
        assertEquals(0, jdbc.queryForObject("select count(*) from realm_client_access", Integer.class));
        send("DELETE", client("App"), null).refused(404, "not_found");
        send("POST", client("App") + "/secret", null).refused(404, "not_found");
    }

    @Test
    void fileEntriesAreNeitherListedNorChanged() throws Exception {
        for (String path : List.of("/users", "/groups", "/grants", "/clients")) {
            assertEquals(List.of(), list(path));
        }
        for (String path : List.of(user("head"), group("file-staff"), client("viewer"))) {
            fetch(path).refused(404, "not_found");
            send("DELETE", path, null).refused(404, "not_found");
        }
        overridden();
        assertEquals(List.of(), list("/clients"));
    }

    @Test
    void publicClientCannotBeGivenASecret() throws Exception {
        send("PUT", client("chth-cli"), Map.of("audiences", List.of(), "scopes", List.of()))
                .refused(409, "already_exists");
        send("POST", client("chth-cli") + "/secret", null).refused(409, "already_exists");
        assertEquals(List.of(), list("/clients"));
    }

    @Test
    void publicRegistrationDetectsExistingDatabaseClient(@Autowired RealmProperties properties,
            @Autowired Realms realms, @Autowired ApplicationCatalog catalog, @Autowired ShippedGrants shipped,
            @Autowired TargetPolicy targets) {
        jdbc.update("insert into realm_clients (realm, client_id, secret_hash, acts_for_users) "
                + "values ('staff', 'chth-cli', 'old', false)");
        assertThrows(IllegalStateException.class,
                () -> new InteractiveClients(properties, realms, catalog, shipped, targets));
    }

    private void overridden() throws Exception {
        for (Reply reply : List.of(send("POST", client("viewer") + "/secret", null),
                send("PUT", client("viewer"), Map.of("audiences", List.of(), "scopes", List.of())))) {
            reply.refused(409, "already_exists");
            assertEquals("The realm's settings hold this client and override the database, so it can only be changed "
                    + "there.", reply.body().get("error_description"));
        }
    }

    @Test
    void aClientThatTheFileOverridesCanOnlyBeDeleted() throws Exception {
        jdbc.update("insert into realm_clients (realm, client_id, secret_hash, acts_for_users) "
                + "values ('staff', 'viewer', 'old', true)");
        jdbc.update("insert into realm_client_access (realm, client_id, kind, name) "
                + "values ('staff', 'viewer', 'scope', 'iac:write')");
        overridden();
        assertEquals("old", jdbc.queryForObject("select secret_hash from realm_clients", String.class));
        assertEquals(List.of(Map.of("clientId", "viewer", "audiences", List.of(), "scopes", List.of("iac:write"),
                "actsForUsers", true)), list("/clients"));
        assertEquals(Set.of("iac:read"), scopes(calls.token("staff", "viewer", "viewer-secret")));

        ok(204, send("DELETE", client("viewer"), null));
        assertEquals(List.of(), list("/clients"));
        assertEquals(0, jdbc.queryForObject("select count(*) from realm_client_access", Integer.class));
        assertEquals(Set.of("iac:read"), scopes(calls.token("staff", "viewer", "viewer-secret")));
    }

    @Test
    void deletingAUserRemovesWhatTheyCouldDo() throws Exception {
        addUser("Carol");
        addUser("dan");
        ok(201, send("PUT", group("team"), Map.of("members", List.of("carol", "dan"))));
        grant("user", "carol", IAM, "iam:tokens");
        grant("group", "carol", IAM, "iam:tokens");
        Object dans = grant("user", "dan", IAM, "iam:tokens");
        String token = calls.token("staff", "carol", PASSWORD).token();
        String carols = pat(token, IAM);
        String other = pat(calls.token("staff", "dan", PASSWORD).token(), IAM);
        assertEquals(List.of("team"), groups("staff", carols));

        ok(204, send("DELETE", user("CAROL"), null));
        calls.token("staff", "carol", PASSWORD).refused(401, "invalid_client");
        fetch(user("carol")).refused(404, "not_found");
        send("DELETE", user("carol"), null).refused(404, "not_found");

        addUser("carol");
        calls.token("staff", "carol", PASSWORD).refused(400, "invalid_scope");
        grant("user", "carol", IAM, "iam:tokens");
        assertEquals(List.of(), groups("staff", calls.token("staff", "carol", PASSWORD).token()));
        calls.asBearer("/realms/staff/groups", carols).refused(401, "invalid_token");
        assertEquals(List.of("team"), groups("staff", other));
        assertEquals(List.of("dan"), ok(200, fetch(group("team"))).get("members"));
        assertTrue(list("/grants").stream().anyMatch(grant -> grant.get("id").equals(dans)));
        assertTrue(list("/grants").stream().anyMatch(grant -> "carol".equals(grant.get("group"))));
    }

    @Test
    void anAdministratorListsAndRevokesAnotherUsersPats() throws Exception {
        addUser("Carol");
        grant("user", "carol", IAM, "iam:tokens");
        String token = pat(calls.token("staff", "carol", PASSWORD).token(), IAM);
        pat(head, IAM);
        String path = "/tokens?user=CAROL";
        List<Map<String, Object>> pats = list(path);
        assertEquals(1, pats.size());
        Map<String, Object> shown = pats.getFirst();
        assertEquals(Set.of("id", "name", "audience", "scope", "expires"), shown.keySet());
        assertEquals("ci", shown.get("name"));
        assertEquals(List.of(IAM), shown.get("audience"));
        assertEquals(List.of("iam:tokens"), shown.get("scope"));
        assertEquals(true, active("staff", token));
        String id = (String) shown.get("id");
        try (CapturedLog log = new CapturedLog(AdminChanges.class)) {
            ok(204, send("DELETE", "/tokens/" + id, null));
            send("DELETE", "/tokens/" + id, null).refused(404, "not_found");
            assertEquals(List.of("admin.tokens.revoke '" + id + "' in realm 'staff' by 'head'"), log.at(Level.INFO));
        }
        assertEquals(false, active("staff", token));
        assertEquals(List.of(), list(path));
    }

    private Object active(String realm, String token) throws Exception {
        Reply reply = calls.form("/realms/" + realm + "/oauth2/introspect", basic("viewer", "viewer-secret"),
                "token", token);
        assertEquals(200, reply.status());
        return reply.body().get("active");
    }

    @Test
    void anAdministratorCannotReachAnotherRealmsPats() throws Exception {
        String token = oldPat("FILEBOB");
        String bob = calls.token("default", "bob", "bobspassword", "scope", "iam:admin").token();
        MockHttpServletResponse response = mvc.perform(to("GET", "default", "/tokens?user=filebob", bob, null))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        List<Map<String, Object>> pats = json.readValue(response.getContentAsString(), new TypeReference<>() {
        });
        assertEquals(1, pats.size());
        assertEquals(Set.of("id", "name", "audience", "scope", "groups", "expires"), pats.getFirst().keySet());
        assertEquals(List.of("iam:tokens"), pats.getFirst().get("scope"));
        assertEquals(List.of(), pats.getFirst().get("groups"));
        String path = "/tokens/" + pats.getFirst().get("id");
        assertEquals(List.of(), list("/tokens?user=filebob"));
        send("DELETE", path, null).refused(404, "not_found");
        assertEquals(true, active("default", token));
        assertEquals(false, revoked(token));
        ok(204, calls.send(to("DELETE", "default", path, bob, null)));
        assertEquals(false, active("default", token));
        assertEquals(true, revoked(token));
    }

    @Test
    void listingPatsNeedsOneUsername() throws Exception {
        for (String path : List.of("/tokens", "/tokens?user=", "/tokens?user=a&user=b")) {
            fetch(path).refused(400, "invalid_request");
        }
    }

    @Test
    void deletingAUserOfTheDefaultRealmRevokesTheirOldPats() throws Exception {
        String bob = calls.token("default", "bob", "bobspassword", "scope", "iam:admin").token();
        assertEquals(201, calls.send(to("PUT", "default", user("zoë"), bob, Map.of())).status());
        String first = oldPat("zoë");
        String second = oldPat("ZOË");
        String others = oldPat("zoe");
        assertEquals(false, revoked(second));
        assertEquals(204, calls.send(to("DELETE", "default", user("Zoë"), bob, null)).status());
        assertEquals(true, revoked(first));
        assertEquals(true, revoked(second));
        assertEquals(false, revoked(others));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a:b", "a/b", "a\\b", "a;b", "a%b", "a\nb", "a\u0000b", "a\u0085b", "a\u2028b", ".", "..",
            " a", "a ", "a\t", "\u2003a", " ", "client:x", "system:x", "system:authenticated",
            "bob\u00a0", "\u00a0bob", "bob\u2007", "\u202fbob", "\u00a0", "b\u200bob", "bob\u200d", "\ufeffbob",
            "b\u202eob", "b\u00adob", "b\udb40\udc41ob"})
    void refusesBadNames(String name) throws Exception {
        for (String path : List.of(user(name), group(name), client(name))) {
            for (String method : List.of("GET", "PUT", "DELETE")) {
                Object body = !method.equals("PUT") ? null : path.startsWith("/users") ? Map.of()
                        : path.startsWith("/groups") ? Map.of("members", List.of())
                        : Map.of("audiences", List.of(), "scopes", List.of());
                assertEquals(400, send(method, path, body).status(), method + " " + path);
            }
        }
        refusesInABody(name);
        if (!name.equals("system:authenticated")) {
            send("POST", "/grants", Map.of("group", name, "audience", IAC, "scopes", List.of()))
                    .refused(400, "invalid_request");
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "\u00a0bob|A name may not begin or end with a space of any kind.",
            "bob\u00a0|A name may not begin or end with a space of any kind.",
            "b\u200bob|A name may not contain control characters or invisible characters.",
            "b:ob|A name may not contain any of : / \\ ; % or a line separator.",
            "..|A name may not be . or .."})
    void saysWhatIsWrongWithAName(String name, String description) throws Exception {
        for (Reply reply : List.of(send("PUT", group("team"), Map.of("members", List.of(name))),
                send("POST", "/grants", Map.of("user", name, "audience", IAC, "scopes", List.of())),
                send("POST", "/grants", Map.of("group", name, "audience", IAC, "scopes", List.of())))) {
            assertEquals(description, reply.refused(400, "invalid_request").body().get("error_description"));
        }
    }

    @Test
    void aNameOfTheWrongLengthSaysSo() throws Exception {
        for (String name : List.of("", "n".repeat(257))) {
            assertEquals("A name needs 1 to 256 characters, also when it is written in lower case.",
                    send("PUT", group("team"), Map.of("members", List.of(name))).refused(400, "invalid_request")
                            .body().get("error_description"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"jürgen", "王小明", "a😀", "a\u00a0b"})
    void aClientIdMustBeAscii(String id) throws Exception {
        for (Reply reply : List.of(fetch(client(id)), send("DELETE", client(id), null),
                send("POST", client(id) + "/secret", null),
                send("PUT", client(id), Map.of("audiences", List.of(), "scopes", List.of())))) {
            assertEquals("A client ID may contain only printable ASCII characters.",
                    reply.refused(400, "invalid_request").body().get("error_description"));
        }
        ok(201, send("PUT", user(id), Map.of()));
    }

    private void refusesInABody(String name) throws Exception {
        send("PUT", group("team"), Map.of("members", List.of(name))).refused(400, "invalid_request");
        send("POST", "/grants", Map.of("user", name, "audience", IAC, "scopes", List.of()))
                .refused(400, "invalid_request");
    }

    @Test
    void refusesNamesThatAreTooLongOrCannotBeWritten() throws Exception {
        String longest = "n".repeat(256);
        ok(201, send("PUT", user(longest), Map.of()));
        ok(201, send("PUT", group(longest), Map.of("members", List.of(longest))));
        // Lower case turns this letter into two characters.
        for (String name : List.of("n".repeat(257), "İ".repeat(200))) {
            send("PUT", user(name), Map.of()).refused(400, "invalid_request");
            refusesInABody(name);
        }
        refusesInABody("");
        send("PUT", group("team"), "{\"members\":[\"a\\ud800\"]}").refused(400, "invalid_request");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Mary Ann", "jürgen", "王小明", "o'neil", "a+b&c=d?e#f", "x@example.org", "...", "😀"})
    void otherNamesWorkThroughThePath(String name) throws Exception {
        ok(201, send("PUT", user(name), Map.of("password", PASSWORD)));
        assertEquals(name, ok(200, fetch(user(name))).get("username"));
        ok(201, send("PUT", group(name), Map.of("members", List.of(name))));
        assertEquals(List.of(name.toLowerCase(Locale.ROOT)), ok(200, fetch(group(name))).get("members"));
        grant("user", name, IAM, "iam:tokens");
        assertEquals(List.of(name), groups("staff", calls.token("staff", name, PASSWORD).token()));
        // Only now, because a client signs in before a user of the same name.
        if (StandardCharsets.US_ASCII.newEncoder().canEncode(name)) {
            secret(name, List.of(), List.of(), false);
            assertEquals(name, ok(200, fetch(client(name))).get("clientId"));
            ok(204, send("DELETE", client(name), null));
        }
        for (String path : List.of(user(name), group(name))) {
            ok(204, send("DELETE", path, null));
        }
    }

    @Test
    void refusesBadNamesAndLongPasswords() throws Exception {
        ok(201, send("PUT", user("carol"), Map.of("password", "é".repeat(36))));
        grant("user", "carol", IAM, "iam:tokens");
        calls.token("staff", "carol", "é".repeat(36)).token();
        for (Object body : List.of(Map.of("password", "é".repeat(36) + "x"), Map.of("password", "x".repeat(73)),
                Map.of("password", ""), Map.of("password", "  "), Map.of("password", "a\u0000a"),
                "{\"password\":\"\\ud800\"}", Map.of("displayName", "x".repeat(257)), Map.of("email", "a\nb"),
                Map.of("displayName", " "), Map.of("username", "dan"), Map.of("serviceAccount", "true"),
                Map.of("password", 5), "[]", "null", "{", "{} {}", "{\"email\":\"a\",\"email\":\"b\"}")) {
            send("PUT", user("carol"), body).refused(400, "invalid_request");
        }
        calls.send(to("PUT", "staff", user("carol"), head, null).contentType("application/json"))
                .refused(400, "invalid_request");
        calls.token("staff", "carol", "é".repeat(36)).token();
    }

    @Test
    void refusesBadListsAudiencesAndScopes() throws Exception {
        for (Object body : List.of("{}", "{\"members\":null}", "{\"members\":[null]}", "{\"members\":\"bob\"}",
                Map.of("members", List.of("bob", "BOB")))) {
            send("PUT", group("team"), body).refused(400, "invalid_request");
        }
        List<List<String>> badScopes = List.of(List.of("a b"), List.of("a\"b"), List.of("a\\b"), List.of("a\tb"),
                List.of("é"), List.of(""), List.of(" "), List.of("a", "a"), List.of("s".repeat(257)));
        List<List<String>> badAudiences = List.of(List.of(""), List.of(" "), List.of("a\u0000"), List.of("a", "a"),
                List.of("a".repeat(513)));
        for (List<String> scopes : badScopes) {
            send("POST", "/grants", Map.of("user", "bob", "audience", IAC, "scopes", scopes))
                    .refused(400, "invalid_request");
            send("PUT", client("app"), Map.of("audiences", List.of(), "scopes", scopes))
                    .refused(400, "invalid_request");
        }
        for (List<String> audiences : badAudiences) {
            send("PUT", client("app"), Map.of("audiences", audiences, "scopes", List.of()))
                    .refused(400, "invalid_request");
            if (audiences.size() == 1) {
                send("POST", "/grants", Map.of("user", "bob", "audience", audiences.getFirst(), "scopes", List.of()))
                        .refused(400, "invalid_request");
            }
        }
        for (Object body : List.of(Map.of("user", "bob", "scopes", List.of()), Map.of("user", "bob", "audience", IAC),
                Map.of("audience", IAC, "scopes", List.of()),
                Map.of("user", "bob", "group", "team", "audience", IAC, "scopes", List.of()))) {
            send("POST", "/grants", body).refused(400, "invalid_request");
        }
        for (Object body : List.of(Map.of("audiences", List.of()), Map.of("scopes", List.of()))) {
            send("PUT", client("app"), body).refused(400, "invalid_request");
        }
        for (String path : List.of("/groups", "/grants", "/clients")) {
            assertEquals(List.of(), list(path));
        }
        secret("app", List.of("a".repeat(512)), List.of("s".repeat(256)), false);
        grant("user", "bob", "a".repeat(512), "s".repeat(256));
    }

    @Test
    void rotatingKeysKeepsCurrentTokensWorking() throws Exception {
        int before = keys();
        ok(204, send("POST", "/keys/rotate", null));
        assertEquals(before + 1, keys());
        assertEquals(List.of(), list("/users"));
        String later = calls.token("staff", "head", "filepass", "resource", IAM).token();
        calls.send(to("GET", "staff", "/users/x", later, null)).refused(404, "not_found");
    }

    private int keys() throws Exception {
        return ((List<?>) calls.fetch("/realms/staff/oauth2/jwks").body().get("keys")).size();
    }

    @Test
    void anAdminOfOneRealmCannotTouchAnother() throws Exception {
        String bob = calls.token("default", "bob", "bobspassword", "scope", "iam:admin").token();
        for (Operation operation : OPERATIONS) {
            calls.send(to(operation.method(), "staff", operation.path().replaceAll("\\{\\w+}", "1"), bob,
                    operation.body())).refused(401, "invalid_token");
        }
        assertEquals(201, calls.send(to("PUT", "default", user("carol"), bob, Map.of("password", PASSWORD)))
                .status());
        fetch(user("carol")).refused(404, "not_found");
        addUser("carol");
        ok(204, send("DELETE", user("carol"), null));
        assertEquals(200, calls.send(to("GET", "default", user("carol"), bob, null)).status());
    }

    @Test
    void creatingTheSameThingAtOnceNeverFails() throws Exception {
        List<Integer> once = new ArrayList<>(Collections.nCopies(CALLERS - 1, 200));
        once.add(201);
        List<Integer> conflicts = new ArrayList<>(List.of(201));
        conflicts.addAll(Collections.nCopies(CALLERS - 1, 409));
        for (int i = 0; i < 10; i++) {
            String name = "racer" + i;
            assertEquals(once, race(() -> send("PUT", user(name), Map.of("password", PASSWORD))));
            assertEquals(once, race(() -> send("PUT", group(name), Map.of("members", List.of("a", "b", name)))));
            assertEquals(once, race(() -> send("PUT", client(name), Map.of("audiences", List.of(IAC), "scopes",
                    List.of("iac:read", "iac:write")))));
            assertEquals(conflicts, race(() -> send("POST", "/grants", Map.of("user", name, "audience", IAC, "scopes",
                    List.of("iac:read", "iac:write")))));
            assertEquals(List.of(204, 404, 404, 404), race(() -> send("DELETE", user(name), null)));
        }
        assertEquals(List.of(), list("/grants"));
        assertTrue(list("/groups").stream().allMatch(group -> group.get("members").equals(List.of("a", "b"))));
    }

    @Test
    void logsEachChangeOnceWithoutSecrets() throws Exception {
        try (CapturedLog log = new CapturedLog(AdminChanges.class)) {
            String secret = secret("app", List.of(IAC), List.of("iac:read"), false);
            addUser("carol");
            ok(200, send("PUT", user("carol"), Map.of("email", "carol@example.org")));
            ok(201, send("PUT", group("team"), Map.of("members", List.of("carol"))));
            Object id = grant("group", "team", IAC, "iac:read");
            ok(204, send("DELETE", "/grants/" + id, null));
            ok(204, send("DELETE", group("team"), null));
            String next = (String) ok(200, send("POST", client("app") + "/secret", null)).get("secret");
            ok(204, send("DELETE", client("app"), null));
            ok(204, send("DELETE", user("carol"), null));
            ok(204, send("POST", "/keys/rotate", null));
            assertEquals(Stream.of("admin.clients.put 'app'", "admin.users.put 'carol'", "admin.users.put 'carol'",
                            "admin.groups.put 'team'", "admin.grants.create 'group team, " + IAC + "'",
                            "admin.grants.delete 'group team, " + IAC + "'", "admin.groups.delete 'team'",
                            "admin.clients.secret 'app'", "admin.clients.delete 'app'", "admin.users.delete 'carol'",
                            "admin.keys.rotate 'RS256'")
                    .map(change -> change + " in realm 'staff' by 'head'").toList(), log.at(Level.INFO));
            for (String hidden : Arrays.asList(PASSWORD, secret, next, "$2", head)) {
                assertFalse(log.all().toString().contains(hidden));
            }
        }
    }

    @Test
    void logsNeitherRefusalsNorANameThatLooksLikeMore() throws Exception {
        try (CapturedLog log = new CapturedLog(AdminChanges.class)) {
            send("DELETE", user("nobody"), null).refused(404, "not_found");
            send("PUT", user("a:b"), Map.of()).refused(400, "invalid_request");
            send("PUT", client("viewer"), Map.of("audiences", List.of(), "scopes", List.of()))
                    .refused(409, "already_exists");
            assertEquals(List.of(), log.all());
            ok(201, send("PUT", user("x' in realm 'y' by 'z"), Map.of()));
            grant("user", "bob", "a\u202eb");
            assertEquals(List.of("admin.users.put 'x\\u0027 in realm \\u0027y\\u0027 by \\u0027z' in realm 'staff' "
                    + "by 'head'", "admin.grants.create 'user bob, a\\u202eb' in realm 'staff' by 'head'"), log.all());
        }
    }
}
