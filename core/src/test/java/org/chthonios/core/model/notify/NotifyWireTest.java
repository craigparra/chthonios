package org.chthonios.core.model.notify;

import org.chthonios.core.conf.jackson.JacksonConf;
import org.chthonios.core.model.user.Refusal;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotifyWireTest {
    private final JsonMapper mapper = new JacksonConf().objectMapper();

    private static DeliveryLine accepted() {
        return new DeliveryLine("mail", "smtp", "accepted", "ref-1", null, false);
    }

    private static DeliveryLine failed() {
        return new DeliveryLine("sms", "telstra", "failed", null, "boom", true);
    }

    private static RecipientReport person(DeliveryLine... lines) {
        return new RecipientReport("alice", null, List.of(lines), List.of(new Skip("im", "opted-out")), false);
    }

    @Test void roundTripAndSuccessRule() {
        var extensions = Map.of("mail", mapper.readTree("{\"subject\":\"Hi\"}"));
        var request = new NotifyRequest("deploy/failed", "warning", new NotifyContent("Text", extensions),
                List.of("alice"), List.of(new GroupTarget("ops", true)));
        assertEquals(request, mapper.readValue(mapper.writeValueAsString(request), NotifyRequest.class));

        var report = new NotifyReport(false, List.of(person(accepted()),
                new RecipientReport(null, "ops", List.of(accepted()), List.of(), true)),
                List.of(new Refusal("bob", Refusal.UNKNOWN)));
        assertFalse(report.successful());
        assertEquals(report, mapper.readValue(mapper.writeValueAsString(report), NotifyReport.class));
        assertTrue(new NotifyReport(false, List.of(person(accepted())), List.of()).successful());

        assertFalse(new NotifyReport(true, List.of(person(accepted()), person(failed())), List.of()).successful());
        assertFalse(new NotifyReport(true, List.of(person()), List.of()).successful());
        assertFalse(new NotifyReport(true, List.of(), List.of()).successful());
        assertFalse(mapper.readValue("{\"successful\":true}", NotifyReport.class).successful());
    }

    @Test void absentListsAndMapsAreEmpty() {
        var request = mapper.readValue("{\"type\":\"a/b\",\"severity\":\"info\",\"content\":{\"text\":\"x\"}}",
                NotifyRequest.class);
        assertTrue(request.users().isEmpty());
        assertTrue(request.groups().isEmpty());
        assertTrue(request.content().extensions().isEmpty());
        var recipient = mapper.readValue("{\"subject\":\"a\"}", RecipientReport.class);
        assertTrue(recipient.deliveries().isEmpty());
        assertTrue(recipient.skipped().isEmpty());
        assertTrue(mapper.readValue("{}", NotifyReport.class).recipients().isEmpty());
    }

    @Test void contentRules() {
        assertThrows(IllegalArgumentException.class, () -> new NotifyContent(null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new NotifyContent("  ", Map.of()));
        for (String bad : List.of("{\"to\":[\"x\"]}", "{\"transports\":{}}", "{\"providers\":{}}", "[]", "\"s\"")) {
            var node = mapper.readTree(bad);
            var e = assertThrows(IllegalArgumentException.class,
                    () -> new NotifyContent("x", Map.of("mail", node)), bad);
            assertFalse(e.getMessage().contains("transports"), e.getMessage());
        }
        assertThrows(IllegalArgumentException.class,
                () -> new NotifyContent("x", Map.of("fax", mapper.readTree("{}"))));
        // Allow-list per transport: callers never choose destinations or senders.
        for (String bad : List.of("cc", "bcc", "from", "replyTo", "zz")) {
            var node = mapper.createObjectNode().put(bad, "x@example.org");
            var e = assertThrows(IllegalArgumentException.class, () -> new NotifyContent("x", Map.of("mail", node)), bad);
            assertFalse(e.getMessage().contains(bad), e.getMessage());
        }
        for (String transport : List.of("sms", "im")) {
            for (String key : List.of("subject", "a", "to")) {
                var node = mapper.createObjectNode().put(key, "x");
                assertThrows(IllegalArgumentException.class, () -> new NotifyContent("x", Map.of(transport, node)),
                        transport + "." + key);
            }
            new NotifyContent("x", Map.of(transport, mapper.createObjectNode()));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new NotifyContent("x", Map.of("inbox", mapper.readTree("{\"html\":\"<p/>\"}"))));
        var mail = new NotifyContent("x", Map.of("mail", mapper.readTree("{\"subject\":\"S\",\"html\":\"<p>x</p>\"}")));
        assertEquals("S", mail.extensions().get("mail").get("subject").stringValue());
        new NotifyContent("x", Map.of("inbox", mapper.readTree("{\"subject\":\"S\",\"data\":{\"k\":1}}")));
        var map = new java.util.HashMap<String, tools.jackson.databind.JsonNode>();
        map.put("mail", null);
        assertThrows(IllegalArgumentException.class, () -> new NotifyContent("x", map));
    }

    @Test void validation() {
        assertThrows(IllegalArgumentException.class, () -> new RecipientReport(null, null, List.of(), List.of(), false));
        assertThrows(IllegalArgumentException.class, () -> new RecipientReport("a", "g", List.of(), List.of(), false));
        assertThrows(IllegalArgumentException.class, () -> new DeliveryLine("mail", "smtp", "sent", null, null, false));
        assertThrows(IllegalArgumentException.class, () -> new DeliveryLine(null, "smtp", "accepted", null, null, false));
        assertNull(new DeliveryLine("mail", null, "failed", null, "no-provider", false).provider());
        assertThrows(IllegalArgumentException.class, () -> new DeliveryLine("mail", null, "accepted", null, null, false));
        assertThrows(IllegalArgumentException.class, () -> new DeliveryLine("mail", null, "unknown", null, null, false));
        assertThrows(IllegalArgumentException.class, () -> new DeliveryLine("mail", " ", "failed", null, null, false));
        for (String reason : List.of("no-address", "opted-out", "no-verified-link", "lookup-failed")) {
            new Skip("im", reason);
        }
        assertThrows(IllegalArgumentException.class, () -> new Skip("im", "because"));
        assertThrows(IllegalArgumentException.class, () -> new Skip(null, "opted-out"));
        var content = new NotifyContent("x", Map.of());
        assertThrows(IllegalArgumentException.class, () -> new NotifyRequest(null, "info", content, null, null));
        assertThrows(IllegalArgumentException.class, () -> new NotifyRequest("a/b", null, content, null, null));
        assertThrows(IllegalArgumentException.class, () -> new NotifyRequest("a/b", "info", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new NotifyRequest("a/b", "info", content, null,
                java.util.Arrays.asList((GroupTarget) null)));
        assertThrows(IllegalArgumentException.class, () -> new GroupTarget(" ", true));
        assertEquals("anything", new NotifyRequest("a/b", "anything", content, null, null).severity());
    }

    @Test void toStringHidesSensitiveData() {
        var content = new NotifyContent("secret-body", Map.of("mail", mapper.readTree("{\"subject\":\"secret-ext\"}")));
        var line = new DeliveryLine("mail", "smtp", "failed", "secret-ref", "secret-error", false);
        var recipient = new RecipientReport("secret-subject", null, List.of(line), List.of(), false);
        var request = new NotifyRequest("secret/type", "info", content, List.of("secret-user"),
                List.of(new GroupTarget("secret-group", false)));
        var report = new NotifyReport(true, List.of(recipient), List.of(new Refusal("secret-name", Refusal.UNKNOWN)));
        for (Object o : List.of(content, line, recipient, request, report)) {
            assertFalse(o.toString().contains("secret"), o.toString());
        }
    }
}
