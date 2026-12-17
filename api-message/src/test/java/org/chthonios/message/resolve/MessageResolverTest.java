package org.chthonios.message.resolve;

import org.chthonios.core.model.message.MessageInput;
import org.chthonios.message.conf.MessageCatalog;
import org.chthonios.message.conf.MessageSettings;
import org.chthonios.message.spi.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class MessageResolverTest {
    private static final String PREFIX = "x-chth-message-";
    private static final Field CONTENT = new Field("content", null, String.class);
    private static final Field TO = new Field("to", null, String[].class);
    private static final Field TAG = new Field("tag", "message-tag", String.class);
    private static final Transport MAIL = new Transport("mail", List.of(CONTENT, TO,
            new Field("cc", null, List.class), new Field("bcc", null, List.class),
            new Field("html", null, Boolean.class), new Field("attachmentsId", "attachments-id", String.class)));
    private static final Transport IM = new Transport("im", List.of(CONTENT, TO));
    private static final JsonMapper JSON = JsonMapper.shared();

    private record Transport(String name, List<Field> fields) implements MessageTransport<MessageContext> {
        public Class<MessageContext> attributes() { return MessageContext.class; }
        public MessageContext resolve(MessageContext input) { throw new AssertionError("Resolver called transport"); }
    }

    private record Factory(String transport, String type, List<Field> fields)
            implements MessageProviderFactory<MessageContext> {
        public Class<MessageContext> attributes() { return MessageContext.class; }
        public MessageProvider<MessageContext> create(ProviderConfiguration config) {
            return (message, context) -> { throw new AssertionError("Resolver prepared provider"); };
        }
    }

    private MessageResolver gateway(Map<String, Object> common, Map<String, Object> mail, Map<String, Object> primary) {
        var settings = new MessageSettings(List.of("mail"), Map.of(
                "mail", new MessageSettings.Transport(List.of("primary"), Map.of(
                        "primary", Map.of("type", "smtp", "defaults", primary)), mail),
                "im", new MessageSettings.Transport(List.of("engineering"), Map.of(
                        "engineering", Map.of("type", "team"),
                        "corporate", Map.of("type", "office")), Map.of())), common, 100, 8);
        var factories = List.of(new Factory("mail", "smtp", List.of()),
                new Factory("im", "team", List.of(TAG, new Field("blocks", null, Map.class),
                        new Field("opaque", null, JsonNode[].class))),
                new Factory("im", "office", List.of(TAG)));
        return new MessageResolver(new MessageCatalog(settings, List.of(IM, MAIL), factories));
    }

    private final MessageResolver resolver = gateway(Map.of(), Map.of(), Map.of());

    private List<ResolvedBranch<?>> resolve(String body, Map<String, String> headers) {
        return resolver.resolve(MessageInput.decode(body.getBytes(UTF_8), "application/json"), headers, "request-id");
    }

    private List<String> names(List<ResolvedBranch<?>> branches) {
        return branches.stream().map(ResolvedBranch::instance).toList();
    }

    @Test
    void invalidTransportIsReportedBeforeNestedProviderErrors() {
        var invalid = assertThrows(MessageResolver.Invalid.class, () -> resolve("""
                {"transports":{"mail":{"providers":{"unknown":{}}}}}
                """, Map.of(PREFIX + "transports", "missing")));
        assertEquals(List.of("transports: unknown selector"), invalid.errors());
    }

    @Test
    void resolveSelectedBranches() {
        var headerOrder = resolve("""
                {"content":"common","transports":{
                  "mail":{"unused":true},
                  "im":{"tag":"shared","providers":{"engineering":{"content":"matched"}}}
                }}
                """, Map.of("X-ChTh-Message-Transports", "im", PREFIX + "im-providers", "engineering, corporate",
                PREFIX + "im-corporate-content", "provider-header", PREFIX + "mail-html", "discarded"));
        assertEquals(List.of("engineering", "corporate"), names(headerOrder));
        assertEquals("matched", headerOrder.getFirst().message().fields().get("content").stringValue());
        var winner = headerOrder.getLast().message().fields();
        assertEquals("provider-header", winner.get("content").stringValue());
        for (var branch : headerOrder) {
            assertEquals("shared", branch.provider().fields().get("tag").stringValue());
            assertFalse(branch.message().fields().containsKey("tag"));
            assertEquals("request-id", branch.message().correlationId());
            assertEquals("request-id", branch.provider().correlationId());
        }
    }

    @Test
    void mergeEveryPrefixOfPrecedenceChain() {
        var levels = List.of("common-default", "transport-default", "provider-default", "common-body",
                "common-header", "transport-body", "transport-header", "provider-body", "provider-header");
        for (int i = 0; i < levels.size(); i++) {
            var configured = gateway(Map.of("content", "common-default"),
                    i < 1 ? Map.of() : Map.of("content", "transport-default"),
                    i < 2 ? Map.of() : Map.of("content", "provider-default"));
            var body = JSON.createObjectNode();
            var mail = body.putObject("transports").putObject("mail");
            var primary = mail.putObject("providers").putObject("primary");
            var headers = new HashMap<String, String>();
            if (i >= 3) body.put("content", "common-body");
            if (i >= 4) headers.put(PREFIX + "content", "common-header");
            if (i >= 5) mail.put("content", "transport-body");
            if (i >= 6) headers.put(PREFIX + "mail-content", "transport-header");
            if (i >= 7) primary.put("content", "provider-body");
            if (i >= 8) headers.put(PREFIX + "mail-primary-content", "provider-header");
            var request = MessageInput.decode(JSON.writeValueAsBytes(body), "application/json");
            var winner = configured.resolve(request, headers, "id").getFirst();
            assertEquals(levels.get(i), winner.message().fields().get("content").stringValue());
        }
    }

    @Test
    void mapOrderIsolationAndReplacement() {
        var branches = resolve("""
                {"cc":["copy"],"bcc":["hidden"],"blocks":{"old":true},"transports":{
                  "mail":{"cc":[]},
                  "im":{"providers":{"engineering":{"blocks":{"new":true}},"corporate":{}}}
                }}
                """, Map.of(PREFIX + "to", "one, two", PREFIX + "im-message-tag", "value"));
        assertEquals(List.of("corporate", "engineering", "primary"), names(branches));
        assertEquals(JSON.readTree("[\"one\",\"two\"]"), branches.getFirst().message().fields().get("to"));
        assertEquals("value", branches.getFirst().provider().fields().get("tag").stringValue());
        assertFalse(branches.getFirst().provider().fields().containsKey("blocks"));
        assertEquals(JSON.readTree("{\"new\":true}"), branches.get(1).provider().fields().get("blocks"));
        var imFields = branches.get(1).message().fields();
        assertFalse(imFields.containsKey("bcc"));
        var cleared = branches.getLast().message().fields();
        assertTrue(cleared.get("cc").isEmpty());
        assertEquals("hidden", cleared.get("bcc").get(0).stringValue());
    }

    @Test
    void onlySelectorsAddDestinations() {
        assertEquals(List.of("primary"), names(resolve("\"text\"", Map.of(PREFIX + "im-engineering-to", "C012"))));
        assertEquals(List.of("primary", "engineering"), names(resolve("{}", Map.of(
                PREFIX + "transports", "mail,im", PREFIX + "im-corporate-content", "ignored"))));
        assertEquals(List.of("corporate"), names(resolve("""
                {"transports":{"im":{"providers":{"engineering":{"unexpected":true}}}}}
                """, Map.of(PREFIX + "im-providers", "corporate"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"transports\":{}}", "{\"transports\":{\"mail\":{\"providers\":{}}}}",
            "{\"transports\":{\"im\":null}}", "{\"transports\":{\"unknown\":{}}}",
            "{\"transports\":{\"im\":{\"providers\":{\"unknown\":{}}}}}",
            "{\"content\":null}", "{\"content\":false}", "{\"to\":\"one\"}", "{\"to\":[7]}",
            "{\"html\":\"true\"}", "{\"unexpected\":true}", "{\"tag\":\"im-only\"}",
            "{\"blocks\":{},\"transports\":{\"im\":{\"providers\":{\"corporate\":{}}}}}"})
    void rejectsInvalidBody(String body) {
        assertThrows(IllegalArgumentException.class, () -> resolve(body, Map.of()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsNullTypedElementsBeforeOverrides(boolean override) {
        Map<String, String> headers = override ? Map.of(PREFIX + "to", "valid") : Map.of();
        var error = assertThrows(MessageResolver.Invalid.class, () -> resolve("{\"to\":[null]}", headers));
        assertEquals(List.of("to: invalid type"), error.errors());
    }

    @Test
    void preservesNullsInOpaqueJson() {
        var branch = resolve("""
                {"opaque":[null],"blocks":{"labels":[null]},"transports":{"im":{}}}
                """, Map.of()).getFirst();
        var fields = branch.provider().fields();
        assertTrue(fields.get("opaque").get(0).isNull());
        assertTrue(fields.get("blocks").get("labels").get(0).isNull());
    }

    @Test
    void rejectsBadSelectorsAndUnsupportedOverrides() {
        int invalidInputsAccepted = 0;
        for (var headers : List.of(Map.of(PREFIX + "transports", ""), Map.of(PREFIX + "transports", "im,"),
                Map.of(PREFIX + "transports", "im, im"), Map.of(PREFIX + "transports", "missing"),
                Map.of(PREFIX + "mail-providers", "primary,primary"), Map.of(PREFIX + "mail-providers", " "),
                Map.of(PREFIX + "mail-providers", "unknown"), Map.of(PREFIX + "unknown", "private"),
                Map.of(PREFIX + "html", "yes"), Map.of(PREFIX + "mail-to", "a\rb"),
                Map.of(PREFIX + "to", "a", "X-CHTH-MESSAGE-TO", "b"), Map.of(PREFIX + "tag", "value"))) {
            try {
                resolve("{}", headers);
                invalidInputsAccepted++;
            } catch (IllegalArgumentException expected) {
                assertFalse(expected.getMessage().contains("private"));
            }
        }
        assertEquals(0, invalidInputsAccepted);
    }

    @Test
    void rejectsMalformedDefaultsEvenWhenOverridden() {
        assertThrows(IllegalArgumentException.class, () ->
                gateway(Map.of("content", List.of("wrong")), Map.of("content", "valid"), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> gateway(Map.of(), Map.of("html", "yes"), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> gateway(Map.of(), Map.of(), Map.of("to", "one")));
    }

    @Test
    void rejectsAmbiguousRenderedHeaders() {
        assertThrows(IllegalArgumentException.class, this::ambiguousHeader);
        assertThrows(IllegalArgumentException.class, this::conflictingAttachmentAliases);
        var branch = resolve("{}", Map.of("X-CHTH-ATTACHMENTS-ID", "ref", PREFIX + "mail-html", "TRUE")).getFirst();
        assertEquals("ref", branch.message().fields().get("attachmentsId").stringValue());
        assertTrue(branch.message().fields().get("html").booleanValue());
    }

    private void ambiguousHeader() {
        // Both transport a-b and provider b of a render x-chth-message-a-b-content.
        var settings = new MessageSettings(List.of(), Map.of(
                "a", new MessageSettings.Transport(List.of(), Map.of("b", Map.of()), Map.of()),
                "a-b", new MessageSettings.Transport(List.of(), Map.of("c", Map.of()), Map.of())), Map.of(), 100, 8);
        new MessageResolver(new MessageCatalog(settings,
                List.of(new Transport("a", List.of(CONTENT)), new Transport("a-b", List.of(CONTENT))),
                List.of(new Factory("a", "b", List.of()), new Factory("a-b", "c", List.of()))));
    }

    private void conflictingAttachmentAliases() {
        resolve("{}", Map.of("x-chth-attachments-id", "one", PREFIX + "mail-attachments-id", "two",
                PREFIX + "transports", "im"));
    }

    @Test
    void captureBeforeFlattening() {
        assertThrows(IllegalArgumentException.class, () ->
                HeaderIndex.capture(List.of(Map.entry(PREFIX + "to", List.of("a", "b")))));
        assertThrows(IllegalArgumentException.class, () -> HeaderIndex.capture(List.of(
                Map.entry(PREFIX + "to", List.of("a")), Map.entry("X-Chth-Message-To", List.of("a")))));
        assertEquals(Map.of(PREFIX + "to", "one,two"), HeaderIndex.capture(List.of(
                Map.entry("Authorization", List.of("private")), Map.entry("X-Chth-Message-To", List.of("one,two")))));
    }

    @Test
    void collectsSafePathsEvenForOverriddenValues() {
        var error = assertThrows(MessageResolver.Invalid.class, () -> resolve("""
                {"content":["secret"],"transports":{"mail":{"providers":{"primary":{"html":"secret"}}}}}
                """, Map.of(PREFIX + "content", "override")));
        assertTrue(error.errors().contains("content: invalid type"));
        assertTrue(error.errors().contains("transports.mail.providers.primary.html: invalid type"));
        assertFalse(error.getMessage().contains("secret"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"transports", "providers", "operation", "status", "errors", "mail-providers"})
    void controlsAndSelectorsCannotBecomeFields(String field) {
        var settings = new MessageSettings(List.of(), Map.of("mail",
                new MessageSettings.Transport(List.of(), Map.of("smtp", Map.of()), Map.of())), Map.of(), 100, 8);
        var mail = new Transport("mail", List.of(new Field(field, null, String.class)));
        var catalog = new MessageCatalog(settings, List.of(mail), List.of(new Factory("mail", "smtp", List.of())));
        assertThrows(IllegalArgumentException.class, () -> new MessageResolver(catalog));
    }

    @Test
    void validatesExplicitSelectorsEvenOnRemovedBranches() {
        assertThrows(IllegalArgumentException.class, () -> resolve("""
                {"transports":{"mail":{"providers":{"unknown":{}}}}}
                """, Map.of(PREFIX + "transports", "im")));
        assertThrows(IllegalArgumentException.class, () -> resolve("{}", Map.of(PREFIX + "im-providers", "unknown")));
        assertThrows(IllegalArgumentException.class, () -> resolve("""
                {"transports":{"mail":{"providers":{}}}}
                """, Map.of(PREFIX + "transports", "im")));
    }

    @Test
    void missingDefaultsCannotSelectImplicitly() {
        var settings = new MessageSettings(List.of(), Map.of("mail",
                new MessageSettings.Transport(List.of(), Map.of("smtp", Map.of()), Map.of())), Map.of(), 100, 8);
        var configured = new MessageResolver(new MessageCatalog(settings, List.of(MAIL),
                List.of(new Factory("mail", "smtp", List.of()))));
        var text = MessageInput.decode("plain".getBytes(UTF_8), "text/plain");
        assertThrows(IllegalArgumentException.class, () -> configured.resolve(text, Map.of(), "id"));
        assertThrows(IllegalArgumentException.class, () ->
                configured.resolve(text, Map.of(PREFIX + "transports", "mail"), "id"));
        var explicit = configured.resolve(text, Map.of(PREFIX + "transports", "mail",
                PREFIX + "mail-providers", "smtp"), "id");
        assertEquals("plain", explicit.getFirst().message().fields().get("content").stringValue());
    }
}
