package org.chthonios.core.model.mail;

import org.chthonios.core.conf.jackson.JacksonConf;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MailInputTest {

    private final JsonMapper mapper = new JacksonConf().objectMapper();
    private final Map<String, String> recipient = Map.of("x-chth-message-to", "one@example.org");

    @Test
    void literalAndOverrides() {
        var literal = MailInput.resolve(mapper.readTree("\"{\\\"n\\\":1}\""), recipient, null);
        var resolved = MailInput.resolve(mapper.readTree("""
                {"to":["one@example.org"],"from":"body@example.org","content":"message"}
                """), Map.of("x-chth-message-mail-from", "ops@example.org"), "default@example.org");

        assertEquals("{\"n\":1}", literal.content());
        assertEquals("ops@example.org", resolved.from());
        assertThrows(IllegalArgumentException.class, this::injectedReply);
        assertThrows(IllegalArgumentException.class, this::unknownField);
        assertFalse(literal.html());
        assertNull(literal.from());
        assertEquals("default@example.org", MailInput.resolve(
                mapper.readTree(mapper.writeValueAsString(literal)), Map.of(), "default@example.org").from());
    }

    private void injectedReply() {
        MailInput.resolve(mapper.readTree("""
                {"content":"message","replyTo":"ops@example.org\\r\\nBcc: hidden@example.org"}
                """), recipient, null);
    }

    private void unknownField() {
        MailInput.resolve(mapper.readTree("""
                {"content":"message","smtpHost":"example.org"}
                """), recipient, null);
    }

    @Test
    void mailOverridesCommonHeadersWhichReplaceBodyFields() {
        var resolved = MailInput.resolve(mapper.readTree("""
                {"to":["old@example.org"],"subject":"old","content":"old","html":false,
                 "replyTo":"old@example.org","attachmentsId":"old"}
                """), Map.of("X-Chth-Message-Mail-To", "two@example.org, one@example.org",
                "x-chth-message-to", "common@example.org",
                "x-chth-message-subject", "common",
                "x-chth-message-mail-reply-to", "reply@example.org",
                "x-chth-message-mail-content", "<p>body</p>",
                "x-chth-message-html", "true",
                "x-chth-message-attachments-id", "common",
                "x-chth-attachments-id", "files"), null);
        assertEquals(List.of("two@example.org", "one@example.org"), resolved.to());
        assertEquals("common", resolved.subject());
        assertEquals("reply@example.org", resolved.replyTo());
        assertEquals("<p>body</p>", resolved.content());
        assertTrue(resolved.html());
        assertEquals("files", resolved.attachmentsId());
    }

    @Test
    void bindsKebabCaseAndLegacyAttachmentHeadersAtMailLevel() {
        var body = mapper.readTree("""
                {"to":["one@example.org"],"content":"text"}
                """);
        var headers = Map.of("x-chth-message-mail-attachments-id", "files", "x-chth-attachments-id", "files",
                "x-chth-message-reply-to", "reply@example.org");
        var result = MailInput.resolve(body, headers, null);
        assertEquals("files", result.attachmentsId());
        assertEquals("reply@example.org", result.replyTo());
    }

    @Test
    void rejectsAmbiguousOrMalformedHeaders() {
        var body = mapper.readTree("""
                {"to":["one@example.org"],"content":"message"}
                """);
        for (var headers : List.of(
                Map.of("x-chth-message-mail-attachments-id", "a", "X-Chth-Attachments-Id", "b"),
                Map.of("x-chth-message-to", "a@example.org", "X-Chth-Message-To", "b@example.org"),
                Map.of("x-chth-message-mail-smtp-host", "example.org"),
                Map.of("x-chth-message-html", "yes"),
                Map.of("x-chth-message-bcc", "two@example.org,"),
                Map.of("x-chth-message-content", "bad\nheader"),
                Map.of("x-chth-message-mail-from", "ops@example.org\r\n"),
                Map.of("x-chth-message-to", "\tone@example.org"),
                Map.of("x-chth-message-subject", "bad\u007fheader"))) {
            assertThrows(IllegalArgumentException.class, () -> MailInput.resolve(body, headers, null));
        }
    }

    @Test
    void rejectsMalformedFieldsWithoutJacksonCoercion() {
        for (var json : List.of("42", "null", "[]", "{}", """
                {"content":"text","subject":null}
                """, """
                {"content":42}
                """, """
                {"content":"text","html":"true"}
                """, """
                {"content":"text","cc":"other@example.org"}
                """, """
                {"content":"text","bcc":[null]}
                """, """
                {"content":"text","subject":"bad\\nheader"}
                """, """
                {"content":"text","attachmentsId":" "}
                """)) {
            assertThrows(IllegalArgumentException.class, () -> MailInput.resolve(mapper.readTree(json), recipient, null));
        }
    }

    @Test
    void requiresAtLeastOneRecipientAcrossAllLists() {
        var body = mapper.readTree("""
                {"to":[],"cc":[],"bcc":[],"content":"line one\\nline two"}
                """);
        assertThrows(IllegalArgumentException.class, () -> MailInput.resolve(body, Map.of(), null));
        var copy = MailInput.resolve(body, Map.of("x-chth-message-cc", "copy@example.org"), null);
        assertEquals(List.of("copy@example.org"), copy.cc());
        assertEquals("line one\nline two", copy.content());
        var blind = MailInput.resolve(body, Map.of("x-chth-message-mail-bcc", "hidden@example.org"), null);
        assertEquals(List.of("hidden@example.org"), blind.bcc());
    }

    @Test
    void validatesOneMailboxPerAddressWithoutExposingIt() {
        var body = mapper.readTree("""
                {"to":["one@example.org"],"content":"text"}
                """);
        for (var field : List.of("to", "cc", "bcc", "from", "reply-to")) {
            var ex = assertThrows(IllegalArgumentException.class, () -> MailInput.resolve(body,
                    Map.of("x-chth-message-" + field, "private"), null));
            assertFalse(ex.toString().contains("private"));
            assertNull(ex.getCause());
        }
        assertThrows(IllegalArgumentException.class, () -> MailInput.resolve(body, Map.of(), "bad"));
        assertThrows(IllegalArgumentException.class, () -> MailInput.resolve(mapper.readTree("""
                {"to":["a@example.org, b@example.org"],"content":"text"}
                """), Map.of(), null));
        assertThrows(IllegalArgumentException.class, () -> MailInput.resolve(mapper.readTree("""
                {"to":["group:;"],"content":"text"}
                """), Map.of(), null));
    }

    @Test
    void validatesDecodedDisplayNamesBeforeSubmission() {
        var body = mapper.readTree("\"message\"");
        var hiddenControls = "=?UTF-8?Q?Name=0D=0AX-Test=3A_value?= <recipient@example.org>";
        assertThrows(IllegalArgumentException.class, () -> MailInput.resolve(body,
                Map.of("x-chth-message-to", hiddenControls), null));
        var valid = "=?UTF-8?Q?Caf=C3=A9?= <recipient@example.org>";
        assertEquals(List.of(valid), MailInput.resolve(body, Map.of("x-chth-message-to", valid), null).to());
    }

    @Test
    void snapshotsRecipientsAndRedactsDiagnostics() {
        var list = new ArrayList<>(List.of("private@example.org"));
        var request = new MailRequest(list, list, list, "private@example.org", "private@example.org",
                "private subject", "private content", true, "private files");
        list.clear();
        for (var addresses : List.of(request.to(), request.cc(), request.bcc())) {
            assertEquals(List.of("private@example.org"), addresses);
            assertThrows(UnsupportedOperationException.class, addresses::clear);
        }
        assertFalse(request.toString().contains("private"));
        assertEquals(request, MailInput.resolve(mapper.readTree(mapper.writeValueAsString(request)), Map.of(), null));
    }

    @Test
    void restrictsWireOutcomesAndRedactsDetails() {
        for (var status : List.of("accepted", "failed", "unknown")) {
            var result = new MailResult(status, "private reference", "private error");
            assertEquals(status, mapper.readTree(mapper.writeValueAsString(result)).get("status").stringValue());
            assertFalse(result.toString().contains("private"));
        }
        assertThrows(IllegalArgumentException.class, () -> new MailResult("success", null, null));
    }
}
