package org.chthonios.iam.realm;

import org.chthonios.core.sdk.Realms.Reply;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.chthonios.iam.realm.oauth.OAuthCalls.basic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks that a user in thousands of groups can do what any other user can. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({PROFILE_IN_MEMORY, "realms"})
@DirtiesContext
class ManyGroupsTest {

    private static final int COUNT = 5_000;
    // Far more than either step needs, so a slow machine passes and a step that never ends does not.
    private static final Duration REASONABLE = Duration.ofSeconds(30);

    @Value("${local.server.port}")
    private int port;
    @Autowired
    private org.chthonios.core.sdk.Realms bus;
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    private JdbcTemplate jdbc;
    private RestClient http;

    @BeforeEach
    void setUp() {
        http = RestClient.builder().baseUrl("http://localhost:" + port + "/realms/default")
                .requestFactory(new JdkClientHttpRequestFactory()).build();
        clean();
    }

    // Other test classes share this database.
    @AfterEach
    void clean() {
        jdbc.update("delete from realm_group_members");
        jdbc.update("delete from realm_groups");
    }

    @Test
    void aUserWithFiveThousandGroupsIsLikeAnyOther() {
        List<String> names = IntStream.range(0, COUNT).mapToObj("group-%04d"::formatted).toList();
        jdbc.batchUpdate("insert into realm_groups (realm, name) values ('default', ?)",
                names.stream().map(name -> new Object[]{name}).toList());
        jdbc.batchUpdate("insert into realm_group_members (realm, group_name, username_key) values ('default', ?, 'ben')",
                names.stream().map(name -> new Object[]{name}).toList());
        String bob = signIn("bob", "bobspassword");

        String ben = assertTimeoutPreemptively(REASONABLE, () -> signIn("ben", "benspassword"));
        assertTrue(Math.abs(ben.length() - bob.length()) <= 20, () -> ben.length() + " and " + bob.length());

        JsonNode overHttp = assertTimeoutPreemptively(REASONABLE, () -> http.get().uri("/groups")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ben).retrieve().body(JsonNode.class));
        assertEquals("ben", overHttp.get("subject").asString());
        assertTrue(texts(overHttp.get("groups")).containsAll(names));

        Reply overBus = assertTimeoutPreemptively(REASONABLE,
                () -> bus.call("default", "groups", "Bearer " + ben, Map.of()));
        assertEquals(200, overBus.status());
        assertEquals(overHttp, overBus.body());
    }

    private String signIn(String username, String password) {
        return http.post().uri("/oauth2/token").header(HttpHeaders.AUTHORIZATION, basic(username, password))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body("grant_type=client_credentials")
                .retrieve().body(JsonNode.class).get("access_token").asString();
    }

    private static List<String> texts(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }
}
