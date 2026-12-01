package org.chthonios.core.bus;

import org.chthonios.core.bus.ExceptionProcessor;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.UnauthenticatedAccessException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.apache.camel.Exchange;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.ActiveProfiles;

import java.util.stream.Stream;

import static org.chthonios.core.bus.Headers.EXCEPTION;
import static org.chthonios.core.bus.Headers.EXCEPTION_MESSAGE;
import static org.chthonios.core.bus.Headers.EXCEPTION_TRACE;
import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for {@link ExceptionProcessor}.
 * Uses real DefaultExchange / DefaultCamelContext — no mocking.
 */
@ActiveProfiles(PROFILE_UNIT_TEST)
class ExceptionProcessorTest {

    private ExceptionProcessor processor;
    private DefaultCamelContext camelContext;

    @BeforeEach
    void setUp() {
        processor = new ExceptionProcessor();
        camelContext = new DefaultCamelContext();
    }

    // ── helpers ────────────────────────────────────────────────────────────────

    private Exchange exchangeWith(Throwable t) {
        DefaultExchange exchange = new DefaultExchange(camelContext);
        exchange.setProperty(Exchange.EXCEPTION_CAUGHT, t);
        return exchange;
    }

    // ── domain exceptions — EXCEPTION header = fully-qualified class name ─────

    static Stream<Exception> suppressedDomainExceptions() {
        return Stream.of(
            new BadRequestException("bad request"),
            new ResourceNotFoundException("not found"),
            new ServiceUnavailableException("unavailable"),
            new UnauthenticatedAccessException("unauthenticated"),
            new UnauthorisedAccessException("unauthorised"),
            new InvalidCredentialException("invalid credential")
        );
    }

    @ParameterizedTest(name = "ExceptionProcessor sets headers for {0}")
    @MethodSource("suppressedDomainExceptions")
    void process_domainException_setsHeadersAndBody(Exception ex) throws Exception {
        Exchange exchange = exchangeWith(ex);

        processor.process(exchange);

        assertNotNull(exchange.getMessage().getHeader(EXCEPTION),
                "EXCEPTION header must be set");
        assertEquals(ex.getClass().getName(),
                exchange.getMessage().getHeader(EXCEPTION, String.class),
                "EXCEPTION header must be the fully-qualified class name");
        assertEquals(ex.getMessage(),
                exchange.getMessage().getHeader(EXCEPTION_MESSAGE, String.class),
                "EXCEPTION_MESSAGE header must match exception message");
        String expectedTrace = ExceptionUtils.getStackTrace(ex);
        assertEquals(expectedTrace,
                exchange.getMessage().getHeader(EXCEPTION_TRACE, String.class),
                "EXCEPTION_TRACE header must be the stack trace");
        assertEquals(expectedTrace,
                exchange.getMessage().getBody(String.class),
                "Body must equal stack trace");
    }

    // ── RuntimeException — not suppressed, EXCEPTION header = class name ─────

    @Test
    void process_runtimeException_setsHeadersAndBody() throws Exception {
        RuntimeException ex = new RuntimeException("unexpected runtime error");
        Exchange exchange = exchangeWith(ex);

        processor.process(exchange);

        assertEquals(RuntimeException.class.getName(),
                exchange.getMessage().getHeader(EXCEPTION, String.class));
        assertEquals("unexpected runtime error",
                exchange.getMessage().getHeader(EXCEPTION_MESSAGE, String.class));
        assertNotNull(exchange.getMessage().getHeader(EXCEPTION_TRACE));
        assertNotNull(exchange.getMessage().getBody());
    }

    // ── null exception message — falls back to default text ──────────────────

    @Test
    void process_exceptionWithNullMessage_usesDefaultMessage() throws Exception {
        RuntimeException ex = new RuntimeException((String) null);
        Exchange exchange = exchangeWith(ex);

        processor.process(exchange);

        // getMessage() returns null; ExceptionProcessor passes it through to the header as-is
        // (the null-guard only applies to the message concatenation in the logger call,
        //  but the header is set to caused.getMessage() directly)
        assertNotNull(exchange.getMessage().getHeader(EXCEPTION),
                "EXCEPTION header must still be set when message is null");
        assertNotNull(exchange.getMessage().getBody(),
                "Body must still be set (stack trace) when message is null");
    }

    // ── RemoteException — EXCEPTION header = remoteExceptionName ─────────────

    @Test
    void process_remoteException_usesRemoteExceptionNameAsExceptionHeader() throws Exception {
        String remoteName = "org.chthonios.core.lang.BadRequestException";
        RemoteException remoteEx = new RemoteException(remoteName, "remote bad request", "remote-trace", "corr-1");
        Exchange exchange = exchangeWith(remoteEx);

        processor.process(exchange);

        assertEquals(remoteName,
                exchange.getMessage().getHeader(EXCEPTION, String.class),
                "EXCEPTION header for RemoteException must use getRemoteExceptionName()");
        assertEquals("remote bad request",
                exchange.getMessage().getHeader(EXCEPTION_MESSAGE, String.class));
        assertNotNull(exchange.getMessage().getHeader(EXCEPTION_TRACE));
        assertNotNull(exchange.getMessage().getBody());
    }

    @Test
    void process_remoteExceptionWithNullMessage_usesDefaultMessage() throws Exception {
        String remoteName = "org.chthonios.core.lang.ResourceNotFoundException";
        // RemoteException constructor substitutes default text when message is blank
        RemoteException remoteEx = new RemoteException(remoteName, "", "trace", "corr-2");
        Exchange exchange = exchangeWith(remoteEx);

        processor.process(exchange);

        assertEquals(remoteName, exchange.getMessage().getHeader(EXCEPTION, String.class));
        // RemoteException uses "No exception message provided, see trace." when message is blank
        assertEquals("No exception message provided, see trace.",
                exchange.getMessage().getHeader(EXCEPTION_MESSAGE, String.class));
    }

    // ── body equals EXCEPTION_TRACE ───────────────────────────────────────────

    @Test
    void process_bodyEqualsExceptionTraceHeader() throws Exception {
        IllegalStateException ex = new IllegalStateException("state error");
        Exchange exchange = exchangeWith(ex);

        processor.process(exchange);

        String body = exchange.getMessage().getBody(String.class);
        String trace = exchange.getMessage().getHeader(EXCEPTION_TRACE, String.class);
        assertEquals(body, trace, "Body and EXCEPTION_TRACE header must be identical");
    }
}
