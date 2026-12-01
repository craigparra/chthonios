package org.chthonios.core.bus;

import org.chthonios.core.bus.CorrelationProcessor;
import org.chthonios.core.lang.ThreadLocalState;
import org.apache.camel.Exchange;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for {@link CorrelationProcessor}.
 * Uses real DefaultExchange / DefaultCamelContext — no mocking.
 * ThreadLocalState is cleared after each test for isolation.
 */
@ActiveProfiles(PROFILE_UNIT_TEST)
class CorrelationProcessorTest {

    private CorrelationProcessor processor;
    private DefaultCamelContext camelContext;

    @BeforeEach
    void setUp() {
        processor = new CorrelationProcessor();
        camelContext = new DefaultCamelContext();
        ThreadLocalState.clear();
    }

    @AfterEach
    void tearDown() {
        ThreadLocalState.clear();
    }

    // ── helper ─────────────────────────────────────────────────────────────────

    private Exchange blankExchange() {
        return new DefaultExchange(camelContext);
    }

    // ── no correlation ID header → UUID generated ─────────────────────────────

    @Test
    void process_noCorrelationIdHeader_generatesUuid() throws Exception {
        Exchange exchange = blankExchange();
        assertNull(exchange.getMessage().getHeader(CORRELATION_ID),
                "Pre-condition: no correlation ID header");

        processor.process(exchange);

        String correlationId = exchange.getMessage().getHeader(CORRELATION_ID, String.class);
        assertNotNull(correlationId, "Processor must set a correlation ID header");
        assertDoesNotThrow(() -> UUID.fromString(correlationId),
                "Generated correlation ID must be a valid UUID");
    }

    @Test
    void process_noCorrelationIdHeader_storesGeneratedUuidInThreadLocalState() throws Exception {
        Exchange exchange = blankExchange();

        processor.process(exchange);

        String headerValue = exchange.getMessage().getHeader(CORRELATION_ID, String.class);
        assertEquals(headerValue, ThreadLocalState.getCorrelationId(),
                "ThreadLocalState must contain the same correlation ID as the exchange header");
    }

    // ── existing correlation ID → preserved ────────────────────────────────────

    @Test
    void process_existingCorrelationId_preservesExistingId() throws Exception {
        String existingId = "existing-correlation-id-123";
        Exchange exchange = blankExchange();
        exchange.getMessage().setHeader(CORRELATION_ID, existingId);

        processor.process(exchange);

        assertEquals(existingId,
                exchange.getMessage().getHeader(CORRELATION_ID, String.class),
                "Processor must not overwrite an existing correlation ID");
    }

    @Test
    void process_existingCorrelationId_storesExistingIdInThreadLocalState() throws Exception {
        String existingId = UUID.randomUUID().toString();
        Exchange exchange = blankExchange();
        exchange.getMessage().setHeader(CORRELATION_ID, existingId);

        processor.process(exchange);

        assertEquals(existingId, ThreadLocalState.getCorrelationId(),
                "ThreadLocalState must store the existing correlation ID");
    }

    // ── empty string correlation ID → treated as missing, new UUID generated ──

    @Test
    void process_emptyStringCorrelationId_generatesNewUuid() throws Exception {
        Exchange exchange = blankExchange();
        exchange.getMessage().setHeader(CORRELATION_ID, "");

        processor.process(exchange);

        String correlationId = exchange.getMessage().getHeader(CORRELATION_ID, String.class);
        assertNotNull(correlationId, "Processor must generate a new ID for empty-string header");
        assertFalse(correlationId.isEmpty(), "Generated ID must not be empty");
        assertDoesNotThrow(() -> UUID.fromString(correlationId),
                "Generated correlation ID must be a valid UUID when existing header is empty string");
    }

    // ── ThreadLocalState isolation: cleared between tests ─────────────────────

    @Test
    void threadLocalState_isCleanAtTestStart() {
        assertNull(ThreadLocalState.getCorrelationId(),
                "ThreadLocalState must be empty at test start (AfterEach clears it)");
    }
}
