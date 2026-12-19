package org.chthonios.notify.send;

import org.chthonios.core.sdk.Iam;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ClientGrantTest {
    private static final JsonMapper MAPPER = JsonMapper.shared();

    static final class StubIam extends Iam {
        final List<Object> calls = new ArrayList<>();
        final int status;
        final JsonNode body;

        StubIam(int status, JsonNode body) { this.status = status; this.body = body; }

        @Override public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters,
                                    String correlationId) {
            calls.add(List.of(realm, operation, authorization, parameters, correlationId));
            return new Reply(status, body);
        }
    }

    private static JsonNode token(String value, long expires) {
        return MAPPER.createObjectNode().put("token_type", "Bearer").put("access_token", value).put("expires_in", expires);
    }

    @Test
    void clientCredentialsForTheAudienceAndScope() throws Exception {
        var iam = new StubIam(200, token("tok-1", 300));

        var bearer = new ClientGrant(iam, "corr-1").bearer("partner", "notify-message", "s3cret",
                "https://message.example", "message:send");

        assertEquals("tok-1", bearer);
        var grant = new ClientGrant(iam, "corr-1").grant("partner", "notify-message", "s3cret",
                "https://message.example", "message:send");
        assertEquals(300, grant.expiresIn());
        assertFalse(grant.toString().contains("tok-1"));
        iam.calls.remove(1);
        assertEquals(List.of(List.of("partner", "token", Iam.basic("notify-message", "s3cret"),
                Map.of("grant_type", "client_credentials", "resource", "https://message.example", "scope", "message:send"),
                "corr-1")), iam.calls);
    }

    @Test
    void refusedOrMalformedGrantsThrow() {
        for (var iam : List.of(new StubIam(401, token("tok", 300)), new StubIam(200, null),
                new StubIam(200, token("tok with space", 300)), new StubIam(200, token("tok", 0)),
                new StubIam(200, MAPPER.createObjectNode().put("token_type", "mac").put("access_token", "t")
                        .put("expires_in", 300)))) {
            var grant = new ClientGrant(iam, "corr-1");
            var thrown = assertThrows(IllegalStateException.class,
                    () -> grant.bearer("default", "c", "secret-value", "aud", "message:send"));
            assertFalse(thrown.getMessage().contains("secret-value"));
        }
        assertEquals("ClientGrant", new ClientGrant(new StubIam(200, null), "c").toString());
    }
}
