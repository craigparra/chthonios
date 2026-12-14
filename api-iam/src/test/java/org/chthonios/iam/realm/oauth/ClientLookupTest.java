package org.chthonios.iam.realm.oauth;

import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.RealmProperties.ApplicationSettings;
import org.chthonios.iam.realm.RealmProperties.Interactive;
import org.chthonios.iam.realm.RealmProperties.InteractiveClient;
import org.chthonios.iam.realm.RealmProperties.RealmSettings;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.ShippedGrants;
import org.chthonios.iam.realm.access.ApplicationCatalog;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.access.RealmClient;
import org.chthonios.iam.realm.access.RealmStore;
import org.chthonios.iam.realm.oauth.OAuthCalls.Reply;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.chthonios.iam.realm.user.UserChain;
import org.chthonios.iam.realm.user.UserSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.IAC;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.chthonios.iam.realm.oauth.OAuthCalls.claims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks what one request asks of a realm's store and user source. */
@SpringBootTest(properties = {
        "chthonios.base-url=http://localhost:8080",
        "chthonios.service.iam.realms.watched.interactive.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
@Import(ClientLookupTest.Conf.class)
@DirtiesContext
class ClientLookupTest {

    private static final String TOKEN = "/realms/watched/oauth2/token";
    private static final String INTROSPECT = "/realms/watched/oauth2/introspect";
    private static final String REVOKE = "/realms/watched/oauth2/revoke";
    private static final String AS_ROBOT = basic("robot", "robot-secret");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private Watched watched;
    private OAuthCalls calls;

    @Autowired
    private Realms realms;
    @Autowired
    private ShippedGrants shipped;
    @Autowired
    private TargetPolicy targets;

    @Test
    void publicRegistrationsCannotClaimMachineIdsOrUseUnsafeRedirects() {
        for (String id : List.of("robot", "offline")) {
            assertThrows(IllegalStateException.class, () -> register(id, "https://client.example/login"));
        }
        for (String redirect : List.of("http://client.example/login", "https://client.example/*",
                "https://client.example/login#fragment", "/login")) {
            assertThrows(IllegalStateException.class, () -> register("other", redirect));
        }
        var clients = register("other", "https://client.example/login");
        assertTrue(clients.find("watched", "other").isPresent());
        assertTrue(clients.find("watched", "chth-cli").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"iac-browser-compute", "chth-cli"})
    void disabledBuiltInsCannotBeReplacedWithCustomCallbacks(String id) {
        assertThrows(IllegalStateException.class, () -> register(id, "https://client.example/login"));
    }

    @Test
    void springLookupByInternalIdKeepsThePublicRegistration() {
        var clients = new RealmClients(Duration.ofMinutes(30), register("other", "https://client.example/login"));
        AuthorizationServerContextHolder.setContext(new RealmContext(realms.find("watched").orElseThrow(),
                AuthorizationServerSettings.builder().build()));
        try {
            var client = clients.findByClientId("other");
            assertEquals(client, clients.findById(client.getId()));
        } finally {
            AuthorizationServerContextHolder.resetContext();
        }
    }

    private InteractiveClients register(String id, String redirect) {
        var client = new InteractiveClient(id, Set.of("authorization_code"), Set.of(redirect), Set.of(IAC),
                Set.of("iac:read"), true);
        var settings = new RealmSettings(null, null, null, null, null, null, null,
                new Interactive(true, false, false, List.of(client)));
        var compute = new ApplicationSettings("https://compute.example/iac", IAC, "compute", Set.of("watched"), true);
        var disabled = new ApplicationSettings(null, null, "offline", Set.of("watched"), false);
        var properties = new RealmProperties(null, null, null, null, Map.of("watched", settings),
                Map.of("offline", disabled, "compute", compute));
        return new InteractiveClients(properties, realms, new ApplicationCatalog(properties.applications(),
                Set.of("watched")), shipped, targets);
    }

    @BeforeEach
    void setUp() {
        calls = new OAuthCalls(mvc, json);
        watched.asked.clear();
        watched.answers = Integer.MAX_VALUE;
        watched.failing = false;
    }

    @Test
    void oneRequestReadsTheClientOnce() throws Exception {
        String token = calls.form(TOKEN, AS_ROBOT, "grant_type", "client_credentials").token();
        assertEquals("client:robot", claims(token).get("sub"));
        assertEquals(List.of("robot"), watched.asked);

        watched.asked.clear();
        assertEquals(true, calls.form(INTROSPECT, AS_ROBOT, "token", token).body().get("active"));
        assertEquals(List.of("robot"), watched.asked);

        watched.asked.clear();
        calls.form(REVOKE, AS_ROBOT, "token", token).refused(400, "unsupported_token_type");
        assertEquals(List.of("robot"), watched.asked);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void aClientDeletedDuringARequestIsRefusedFromTheNextOne(int answers) throws Exception {
        watched.answers = answers;
        // The request is decided on what the first read found.
        for (int i = 0; i < answers; i++) {
            assertEquals(200, calls.form(TOKEN, AS_ROBOT, "grant_type", "client_credentials").status());
        }
        calls.form(TOKEN, AS_ROBOT, "grant_type", "client_credentials").refused(401, "invalid_client");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0000", "ro\u0000bot", "%00", "a%0Ab", "a\nb", "a%7Fb", "a%C2%85b"})
    void aNameWithAControlCharacterIsRefusedBeforeAnythingIsAsked(String name) throws Exception {
        watched.failing = true;
        for (String path : List.of(TOKEN, INTROSPECT, REVOKE)) {
            calls.form(path, basic(name, "x"), "grant_type", "client_credentials", "token", "x")
                    .refused(401, "invalid_client");
        }
        String sent = URLDecoder.decode(name, StandardCharsets.UTF_8);
        for (String path : List.of(TOKEN, INTROSPECT, REVOKE)) {
            calls.form(path, null, "grant_type", "client_credentials", "token", "x", "client_id", sent,
                    "client_secret", "x").refused(401, "invalid_client");
        }
        assertEquals(List.of(), watched.asked);
    }

    @Test
    void aTokenWithAControlCharacterIsOnlyAnInvalidToken() throws Exception {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"alg\":\"RS256\",\"kid\":\"\\u0000\"}".getBytes(StandardCharsets.UTF_8));
        for (String token : List.of("\u0000", "pat-\u0000", "a.\u0000.c", header + ".e30.AA")) {
            Reply found = calls.form(INTROSPECT, AS_ROBOT, "token", token);
            assertEquals(200, found.status());
            assertEquals(Map.of("active", false), found.body());
            assertEquals(200, calls.form(REVOKE, AS_ROBOT, "token", token).status());
        }
    }

    /** Remembers what it is asked, and can be told to fail or to lose its client. */
    static class Watched implements RealmStore, UserSource {

        private static final RealmClient ROBOT = new RealmClient("robot",
                "{bcrypt}" + new BCryptPasswordEncoder(4).encode("robot-secret"), Set.of(IAC), Set.of("iac:read"), false);

        private final List<String> asked = new ArrayList<>();
        private int answers;
        private boolean failing;

        private void ask(String name) {
            asked.add(name);
            if (failing) {
                throw new SourceUnavailableException("The watched store was asked");
            }
        }

        @Override
        public Optional<RealmClient> client(String clientId) {
            ask(clientId);
            return clientId.equals("robot") && answers-- > 0 ? Optional.of(ROBOT) : Optional.empty();
        }

        @Override
        public Optional<RealmUser> find(String username) {
            ask(username);
            return Optional.empty();
        }

        @Override
        public String name() {
            return "watched";
        }

        @Override
        public boolean passwordMatches(RealmUser user, String password) {
            return false;
        }

        @Override
        public Set<String> groups(RealmUser user) {
            return Set.of();
        }

        @Override
        public Set<String> groupsListing(String username) {
            return Set.of();
        }

        @Override
        public List<Grant> grants(String username, Set<String> groups) {
            return List.of();
        }
    }

    // Not annotated, because the application's component scan would add it to every other test.
    static class Conf {

        @Bean
        Watched watched() {
            return new Watched();
        }

        @Bean
        @Primary
        Realms watchedRealms(Watched watched) {
            return new Realms(List.of(new Realm("watched", "http://localhost:8080/iam/realms/watched", "RS256",
                    PasswordForToken.EVERYONE, new UserChain(List.of(watched)), List.of(watched))));
        }
    }
}
