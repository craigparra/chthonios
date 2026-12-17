package org.chthonios.core.bus;

import org.apache.camel.Exchange;
import org.apache.camel.attachment.AttachmentMessage;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.Attachments;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AttachmentsProcessorTest {
    private final String secretId = "private-group-987";
    private final DefaultCamelContext camel = new DefaultCamelContext();
    private final JsonMapper json = JsonMapper.builder().build();
    private final Attachments cache = spy(new Attachments());
    private final AttachmentsProcessor processor = new AttachmentsProcessor();
    private final Map<String, String> files = new LinkedHashMap<>();
    private int reads;
    private String lookupCorrelation;
    private String ttl;
    private String idle;
    private boolean missingBody;
    private IOException failure;

    @BeforeEach
    void start() throws Exception {
        camel.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                errorHandler(noErrorHandler());
                from("direct:cache").process(AttachmentsProcessorTest.this::cacheOperation);
            }
        });
        camel.start();
        cache.setProducer(camel.createProducerTemplate());
        cache.setObjectMapper(json);
        ReflectionTestUtils.setField(cache, "uri", "direct:cache");
        processor.setAttachments(cache);
    }

    private void cacheOperation(Exchange exchange) {
        var message = exchange.getMessage();
        assertEquals(secretId, message.getHeader(CACHE_NAMESPACE));
        String key = message.getHeader(CACHE_KEY, String.class);
        String reply = null;
        switch (message.getHeader(CACHE_OPERATION, String.class)) {
            case CACHE_OPERATION_PUT -> {
                ttl = message.getHeader(CACHE_TTL, String.class);
                idle = message.getHeader(CACHE_IDLE, String.class);
                files.put(key, json.readValue(message.getBody(String.class), String.class));
            }
            case CACHE_OPERATION_MAP -> {
                reads++;
                lookupCorrelation = message.getHeader(CORRELATION_ID, String.class);
                if (failure != null) exchange.setException(failure);
                if (!missingBody) reply = json.writeValueAsString(files);
            }
            case CACHE_OPERATION_REMOVE -> files.remove(key);
            case CACHE_OPERATION_CLEAR -> files.clear();
            default -> fail("Unexpected cache operation");
        }
        message.setBody(reply);
    }

    @AfterEach
    void stop() {
        camel.stop();
        ThreadLocalState.clear();
    }

    private Exchange referenced() {
        var exchange = new DefaultExchange(camel);
        exchange.getIn().setHeader(ATTACHMENTS_ID, secretId);
        return exchange;
    }

    private AttachmentMessage read() throws Exception {
        var exchange = referenced();
        processor.process(exchange);
        return exchange.getIn(AttachmentMessage.class);
    }

    @Test
    void twoReadersAndExpiry() throws Exception {
        files.put("résumé 1.pdf", "AP8=");
        files.put("note.txt", "QQ==");
        var first = read();
        assertEquals(2, first.getAttachments().size());
        assertEquals("application/pdf", first.getAttachment("résumé 1.pdf").getContentType());
        assertArrayEquals(new byte[]{0, -1}, first.getAttachment("résumé 1.pdf").getInputStream().readAllBytes());
        assertArrayEquals(new byte[]{65}, first.getAttachment("note.txt").getInputStream().readAllBytes());
        assertEquals(2, files.size());

        files.remove("résumé 1.pdf");
        var second = read();
        assertEquals(1, second.getAttachments().size());
        assertEquals("text/plain", second.getAttachment("note.txt").getContentType());
        assertArrayEquals(new byte[]{65}, second.getAttachment("note.txt").getInputStream().readAllBytes());
        verify(cache, never()).clear(anyString());
        assertThrows(IllegalArgumentException.class, this::expiredGroup);
        assertEquals(3, reads);
    }

    private void expiredGroup() throws Exception {
        files.clear();
        read();
    }

    @Test
    void missingGroupFailsTheSend() {
        var error = assertThrows(IllegalArgumentException.class, this::read);
        assertFalse(error.toString().contains(secretId));
    }

    @Test
    void cacheLookupUsesExchangeCorrelationOverThreadState() throws Exception {
        ThreadLocalState.putCorrelationId("previous-request");
        files.put("note.txt", "QQ==");
        var exchange = referenced();
        exchange.getIn().setHeader(CORRELATION_ID, "mail-request");

        processor.process(exchange);

        assertEquals("mail-request", lookupCorrelation);
        assertEquals("previous-request", ThreadLocalState.getCorrelationId());
        assertEquals(1, reads);
    }

    @Test
    void missingCacheBodyIsEmptyButCannotSatisfyAReference() throws Exception {
        missingBody = true;
        ThreadLocalState.putCorrelationId("test-correlation");
        var reply = cache.get(secretId);
        assertEquals(Map.of(), reply.getBody());
        assertEquals("test-correlation", reply.getHeader(CORRELATION_ID));
        assertThrows(IllegalArgumentException.class, this::read);
    }

    @Test
    void missingCacheBodyListsNoFiles() throws Exception {
        missingBody = true;
        assertTrue(cache.list(secretId).getBody().isEmpty());
    }

    @Test
    void cacheFailurePropagates() {
        failure = new IOException("synthetic cache failure");
        assertSame(failure, assertThrows(IOException.class, this::read));
    }

    @Test
    void absentReferenceSkipsLookup() throws Exception {
        var exchange = new DefaultExchange(camel);
        exchange.getIn().setBody("plain");
        processor.process(exchange);
        assertEquals("plain", exchange.getIn().getBody());
        assertFalse(exchange.getIn(AttachmentMessage.class).hasAttachments());
        assertEquals(0, reads);
    }

    @Test
    void blankReferenceIsInvalid() {
        var exchange = referenced();
        exchange.getIn().setHeader(ATTACHMENTS_ID, "");
        assertThrows(IllegalArgumentException.class, () -> processor.process(exchange));
        assertEquals(0, reads);
    }

    @Test
    void explicitRemovalAndClearStillGovernLifetime() throws Exception {
        cache.add(secretId, "first", new byte[]{1}, "90", "45");
        assertEquals("90", ttl);
        assertEquals("45", idle);
        cache.add(secretId, "empty", new byte[0], "60");
        assertEquals("0", idle);
        cache.remove(secretId, "first");
        var message = read();
        assertEquals(Set.of("empty"), message.getAttachments().keySet());
        assertEquals(0, message.getAttachment("empty").getInputStream().readAllBytes().length);
        assertEquals(Set.of("empty"), files.keySet());
        cache.clear(secretId);
        assertTrue(files.isEmpty());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void diagnosticsHideTheGroup(CapturedOutput output) throws Exception {
        cache.add(secretId, "note.txt", new byte[]{1}, "60");
        read();
        cache.remove(secretId, "note.txt");
        cache.clear(secretId);
        String logs = output.getAll();
        assertFalse(logs.contains(secretId));
    }

    @Test
    void corruptBase64RejectsTheWholeGroup() {
        files.put("good.txt", "QQ==");
        files.put("bad.txt", "!!==");
        assertRejectedWithoutAttachments();
    }

    @Test
    void missingBytesRejectTheWholeGroup() {
        files.put("bad.txt", null);
        assertRejectedWithoutAttachments();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", ".", "..", "../note", "dir\\note", "bad\r\nname", "bad\0name", "C:note"})
    void unsafeNamesRejectTheWholeGroup(String name) {
        files.put("good.txt", "QQ==");
        files.put(name, "QQ==");
        assertRejectedWithoutAttachments();
    }

    private void assertRejectedWithoutAttachments() {
        var exchange = referenced();
        assertThrows(IllegalArgumentException.class, () -> processor.process(exchange));
        assertTrue(exchange.getIn(AttachmentMessage.class).getAttachments().isEmpty());
        assertFalse(files.isEmpty());
    }

    @Test
    void atMostThirtyTwoFiles() throws Exception {
        for (int i = 0; i < 32; i++) files.put("file" + i, "QQ==");
        assertEquals(32, read().getAttachments().size());
        files.put("next", "QQ==");
        assertThrows(IllegalArgumentException.class, () -> cache.get(secretId));
        assertRejectedWithoutAttachments();
    }

    @Test
    void tenMiBOfDecodedBytesAcrossFiles() throws Exception {
        files.put("first", Base64.getEncoder().encodeToString(new byte[10 * 1024 * 1024 - 1]));
        files.put("second", "QQ==");
        var message = read();
        assertEquals(10 * 1024 * 1024 - 1, message.getAttachment("first").getInputStream().readAllBytes().length);
        assertArrayEquals(new byte[]{65}, message.getAttachment("second").getInputStream().readAllBytes());
        files.put("second", "QUI=");
        assertThrows(IllegalArgumentException.class, () -> cache.get(secretId));
        assertRejectedWithoutAttachments();
    }
}
