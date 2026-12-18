package org.chthonios.iam.realm.user;

import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.core.sdk.Iam;
import org.chthonios.iam.conf.SwitchableSource;
import org.chthonios.iam.realm.oauth.OAuthCalls;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The realm {@code people} has file, database and LDAP users; {@code others} is another realm with the scope. */
// The bus answers through the running servlet, so the server is started.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "chthonios.service.iam.realms.people.sources=file,db,ldap",
        "chthonios.service.iam.realms.people.users[0].username=fileuser",
        "chthonios.service.iam.realms.people.users[0].password=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.people.users[0].display-name=File User",
        "chthonios.service.iam.realms.people.clients[0].id=directory",
        "chthonios.service.iam.realms.people.clients[0].secret=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.people.clients[0].audiences=${chthonios.service.iam.audience}",
        "chthonios.service.iam.realms.people.clients[0].scopes=iam:directory",
        "chthonios.service.iam.realms.people.clients[1].id=groups",
        "chthonios.service.iam.realms.people.clients[1].secret=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.people.clients[1].audiences=${chthonios.service.iam.audience}",
        "chthonios.service.iam.realms.people.clients[1].scopes=iam:groups",
        "chthonios.service.iam.realms.others.sources=file",
        "chthonios.service.iam.realms.others.clients[0].id=directory",
        "chthonios.service.iam.realms.others.clients[0].secret=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.others.clients[0].audiences=${chthonios.service.iam.audience}",
        "chthonios.service.iam.realms.others.clients[0].scopes=iam:directory",
        "chthonios.service.iam.realms.shadowed.sources=ldap,db",
        "chthonios.service.iam.realms.shadowed.clients[0].id=directory",
        "chthonios.service.iam.realms.shadowed.clients[0].secret=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.shadowed.clients[0].audiences=${chthonios.service.iam.audience}",
        "chthonios.service.iam.realms.shadowed.clients[0].scopes=iam:directory",
        "chthonios.service.iam.realms.outage.sources=switchable,db",
        "chthonios.service.iam.realms.outage.clients[0].id=directory",
        "chthonios.service.iam.realms.outage.clients[0].secret=" + DirectoryApiTest.HASH,
        "chthonios.service.iam.realms.outage.clients[0].audiences=${chthonios.service.iam.audience}",
        "chthonios.service.iam.realms.outage.clients[0].scopes=iam:directory"})
@AutoConfigureMockMvc
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class DirectoryApiTest {

    /** bcrypt of {@code viewer-secret}. */
    static final String HASH = "{bcrypt}$2a$10$dgNDlu6gozMo4Q4.yqoW5.XXUkvX0gZnzZpXCPHaa0sGXH5pTxEwq";
    private static final String SECRET = "viewer-secret";
    private static final String DIRECTORY = "/realms/people/directory";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate jdbc;
    @Autowired
    private Iam bus;
    @Autowired
    private SwitchableSource switchable;

    private record Reply(int status, JsonNode body) {
    }

    @Test
    void listsFileAndDbUsersOnly() throws Exception {
        OAuthCalls calls = new OAuthCalls(mvc, json);
        jdbc.update("insert into realm_users (realm, username_key, username, service_account, display_name, email) "
                + "values ('people', 'dbuser', 'dbuser', true, 'Db User', 'db@example.org')");
        try {
            Reply withoutScope = fetch(calls.token("people", "groups", SECRET).token());
            Reply elsewhere = fetch(calls.token("others", "directory", SECRET).token());
            String token = calls.token("people", "directory", SECRET).token();
            Reply withScope = fetch(token);

            assertEquals(403, withoutScope.status());
            assertEquals("insufficient_scope", withoutScope.body().get("error").asString());
            assertEquals(401, elsewhere.status());
            assertEquals("invalid_token", elsewhere.body().get("error").asString());
            assertEquals(200, withScope.status());
            assertEquals(Set.of("fileuser", "dbuser"), subjects(withScope));
            assertNotNull(id(withScope, "dbuser"));
            UUID.fromString(id(withScope, "dbuser"));
            assertEquals("file:fileuser", id(withScope, "fileuser"));
            JsonNode db = entry(withScope, "dbuser");
            assertEquals(Set.of("subject", "id", "displayName", "email", "serviceAccount"),
                    new HashSet<>(db.propertyNames()));
            assertEquals("Db User", db.get("displayName").asString());
            assertEquals("db@example.org", db.get("email").asString());
            assertTrue(db.get("serviceAccount").asBoolean());
            JsonNode file = entry(withScope, "fileuser");
            assertEquals("File User", file.get("displayName").asString());
            assertTrue(file.get("email").isNull());
            assertFalse(file.get("serviceAccount").asBoolean());

            Iam.Reply overBus = bus.call("people", "directory", Iam.bearer(token), Map.of());
            assertEquals(200, overBus.status());
            assertEquals(withScope.body(), overBus.body());
            assertEquals(403, bus.call("people", "directory",
                    Iam.bearer(calls.token("people", "groups", SECRET).token()), Map.of()).status());
        } finally {
            jdbc.update("delete from realm_users where realm = 'people'");
        }
    }

    /** LDAP comes first in {@code shadowed} and knows bob, so sign-in never reaches the database's bob. */
    @Test
    void aUserAnEarlierSourceKnowsIsLeftOutAndAnOutageIsNeverAShortList() throws Exception {
        OAuthCalls calls = new OAuthCalls(mvc, json);
        jdbc.update("insert into realm_users (realm, username_key, username, display_name, email) values "
                + "('shadowed', 'bob', 'bob', 'Other Bob', 'other@example.org'), "
                + "('shadowed', 'dbonly', 'dbonly', null, null), ('outage', 'dbonly', 'dbonly', null, null)");
        try {
            Reply shadowed = fetch("/realms/shadowed/directory", calls.token("shadowed", "directory", SECRET).token());
            assertEquals(200, shadowed.status());
            assertEquals(Set.of("dbonly"), subjects(shadowed));

            String outage = calls.token("outage", "directory", SECRET).token();
            assertEquals(Set.of("dbonly"), subjects(fetch("/realms/outage/directory", outage)));
            switchable.available(false);
            Reply down = fetch("/realms/outage/directory", outage);
            assertEquals(503, down.status());
            assertEquals("temporarily_unavailable", down.body().get("error").asString());
        } finally {
            switchable.available(true);
            jdbc.update("delete from realm_users where realm in ('shadowed', 'outage')");
        }
    }

    /** A database that had users before the migration gives each one an ID, and keeps it across restarts. */
    @Test
    void theMigrationGivesExistingUsersAStableId() {
        try (HikariDataSource dataSource = IamTestDatabase.empty()) {
            Flyway.configure().dataSource(dataSource).locations(IamTestDatabase.LOCATION)
                    .target(MigrationVersion.fromVersion("1.0.0.008")).load().migrate();
            JdbcTemplate old = new JdbcTemplate(dataSource);
            for (String name : List.of("existing", "other")) {
                old.update("insert into realm_users (realm, username_key, username) values ('default', ?, ?)",
                        name, name);
            }
            old.update("insert into realm_users (realm, username_key, username) values ('partners', 'existing', "
                    + "'existing')");

            Flyway latest = Flyway.configure().dataSource(dataSource).locations(IamTestDatabase.LOCATION).load();
            assertEquals(1, latest.migrate().migrationsExecuted);
            String existingIdBefore = idOf(new DbSource(old, "default"), "existing");
            assertEquals(0, latest.migrate().migrationsExecuted);
            String existingIdAfterRestart = idOf(new DbSource(new JdbcTemplate(dataSource), "default"), "existing");

            assertEquals(existingIdBefore, existingIdAfterRestart);
            UUID.fromString(existingIdBefore);
            assertEquals(existingIdBefore, new DbSource(old, "default").find("EXISTING").orElseThrow().id());
            assertFalse(existingIdBefore.equals(idOf(new DbSource(old, "default"), "other")));
            assertFalse(existingIdBefore.equals(idOf(new DbSource(old, "partners"), "existing")));

            old.update("insert into realm_users (realm, username_key, username) values ('default', 'new', 'new')");
            UUID.fromString(idOf(new DbSource(old, "default"), "new"));
            assertThrows(DuplicateKeyException.class, () -> old.update("insert into realm_users (realm, username_key, "
                    + "username, user_id) values ('default', 'copy', 'copy', ?)", UUID.fromString(existingIdBefore)));
            old.update("insert into realm_users (realm, username_key, username, user_id) values "
                    + "('elsewhere', 'copy', 'copy', ?)", UUID.fromString(existingIdBefore));
        }
    }

    private static String idOf(DbSource source, String username) {
        return source.list().stream().filter(user -> user.username().equals(username)).findFirst().orElseThrow().id();
    }

    private Reply fetch(String token) throws Exception {
        return fetch(DIRECTORY, token);
    }

    private Reply fetch(String path, String token) throws Exception {
        MvcResult result = mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andReturn();
        return new Reply(result.getResponse().getStatus(),
                json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)));
    }

    private static Set<String> subjects(Reply reply) {
        assertTrue(reply.body().isArray());
        Set<String> subjects = new HashSet<>();
        reply.body().forEach(entry -> subjects.add(entry.get("subject").asString()));
        assertEquals(reply.body().size(), subjects.size());
        return subjects;
    }

    private static JsonNode entry(Reply reply, String subject) {
        List<JsonNode> found = new java.util.ArrayList<>();
        reply.body().forEach(entry -> {
            if (entry.get("subject").asString().equals(subject)) {
                found.add(entry);
            }
        });
        assertEquals(1, found.size());
        return found.getFirst();
    }

    private static String id(Reply reply, String subject) {
        JsonNode id = entry(reply, subject).get("id");
        return id == null || id.isNull() ? null : id.asString();
    }
}
