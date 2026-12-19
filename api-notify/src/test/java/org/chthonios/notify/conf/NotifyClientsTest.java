package org.chthonios.notify.conf;

import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.sdk.Iam;
import org.chthonios.notify.service.NotifyService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NotifyClientsTest {
    private static final JsonMapper MAPPER = JsonMapper.shared();
    private static final ResolveReply EMPTY = new ResolveReply(List.of(), List.of(), List.of(), Instant.EPOCH, false);

    static final class StubIam extends Iam {
        final List<Object> calls = new ArrayList<>();

        @Override public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters,
                                    String correlationId) {
            calls.add(List.of(realm, authorization, parameters, correlationId));
            JsonNode body = MAPPER.createObjectNode().put("token_type", "Bearer")
                    .put("access_token", "tok-" + parameters.get("scope")).put("expires_in", 300);
            return new Reply(200, body);
        }
    }

    private static RemoteExchange<ResolveReply> reply(String status, ResolveReply body) {
        var exchange = new RemoteExchange<>(body);
        exchange.setHeader("x-chth-user-status", status);
        return exchange;
    }

    @Test
    void messageTokensUseTheMessageClient() throws Exception {
        var iam = new StubIam();
        var client = new NotifyClients.Client("notify-message", "m-secret", "https://message.example");

        var bearer = NotifyClients.tokens(iam, client).bearer("partner", "corr-1");

        assertEquals("tok-message:send", bearer.token());
        assertEquals(List.of(List.of("partner", Iam.basic("notify-message", "m-secret"),
                Map.of("grant_type", "client_credentials", "resource", "https://message.example", "scope", "message:send"),
                "corr-1")), iam.calls);
    }

    @Test
    void resolveFetchesAUserResolveBearerPerCall() throws Exception {
        var iam = new StubIam();
        var client = new NotifyClients.Client("user-notify", "u-secret", "https://user.example");
        var seen = new ArrayList<Map<String, String>>();
        var request = new ResolveRequest(List.of("alice"), List.of(), "deploy/failed");
        var resolver = NotifyClients.resolver(iam, (sent, headers) -> {
            assertSame(request, sent);
            seen.add(headers);
            return reply("200", EMPTY);
        }, client);

        assertSame(EMPTY, resolver.resolve("partner", request, "corr-1"));
        resolver.resolve("partner", request, "corr-2");

        assertEquals(List.of(Map.of("Authorization", "Bearer tok-user:resolve", "x-chth-correlation-id", "corr-1"),
                Map.of("Authorization", "Bearer tok-user:resolve", "x-chth-correlation-id", "corr-2")), seen);
        assertEquals(2, iam.calls.size());
        assertEquals(List.of("partner", Iam.basic("user-notify", "u-secret"),
                Map.of("grant_type", "client_credentials", "resource", "https://user.example", "scope", "user:resolve"),
                "corr-1"), iam.calls.getFirst());
    }

    @Test
    void refusedResolveThrows() {
        var client = new NotifyClients.Client("user-notify", "u-secret", "https://user.example");
        var request = new ResolveRequest(List.of("alice"), List.of(), null);
        var answers = new java.util.LinkedHashMap<RemoteExchange<ResolveReply>, String>();
        answers.put(reply("403", null), "status-403");
        answers.put(reply("503", null), "status-503");
        answers.put(reply("200", null), "status-200");
        answers.put(reply(null, EMPTY), "status-none");
        answers.put(reply("4xx\nforged", null), "status-invalid");
        answers.forEach((answer, reason) -> {
            var resolver = NotifyClients.resolver(new StubIam(), (sent, headers) -> answer, client);
            var thrown = assertThrows(NotifyService.ResolveFailure.class, () -> resolver.resolve("partner", request, "corr-1"));
            assertEquals(reason, thrown.reason());
            assertEquals("Resolve failed: " + reason, thrown.getMessage());
        });
        var nullReply = NotifyClients.resolver(new StubIam(), (sent, headers) -> null, client);
        assertEquals("no-reply", assertThrows(NotifyService.ResolveFailure.class,
                () -> nullReply.resolve("partner", request, "corr-1")).reason());
    }

    @Test
    void refusedResolveGrantSaysSo() {
        var client = new NotifyClients.Client("user-notify", "u-secret", "https://user.example");
        var refusing = new Iam() {
            @Override public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters,
                                        String correlationId) {
                return new Reply(401, null);
            }
        };
        var resolver = NotifyClients.resolver(refusing, (sent, headers) -> fail("no resolve without a bearer"), client);
        var thrown = assertThrows(NotifyService.ResolveFailure.class,
                () -> resolver.resolve("partner", new ResolveRequest(List.of("alice"), List.of(), null), "corr-1"));
        assertEquals("no-grant", thrown.reason());
    }

    @Test
    void unconfiguredClientNeverAsksIam() {
        var iam = new StubIam();
        for (var client : List.of(new NotifyClients.Client("", "pw-1", "aud"), new NotifyClients.Client("id", null, "aud"),
                new NotifyClients.Client("id", "pw-1", " "))) {
            assertThrows(IllegalStateException.class, () -> NotifyClients.tokens(iam, client).bearer("partner", "c"));
        }
        assertEquals(List.of(), iam.calls);
        assertFalse(new NotifyClients.Client("id", "pw-1", "aud").toString().contains("pw-1"));
    }
}
