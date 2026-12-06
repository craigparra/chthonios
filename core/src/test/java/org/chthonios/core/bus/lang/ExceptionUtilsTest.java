package org.chthonios.core.bus.lang;

import org.chthonios.core.lang.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.ActiveProfiles;

import java.util.stream.Stream;

import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles(PROFILE_UNIT_TEST)
class ExceptionUtilsTest {

    // ── loggingIsSuppressedFor(Throwable) ────────────────────────────────────

    static Stream<Throwable> suppressedDomainExceptions() {
        return Stream.of(
            new BadRequestException("bad"),
            new InvalidCredentialException("cred"),
            new ResourceNotFoundException("notfound"),
            new ServiceUnavailableException("unavail"),
            new UnauthenticatedAccessException("unauth"),
            new UnauthorisedAccessException("unauthorised")
        );
    }

    @ParameterizedTest(name = "loggingIsSuppressedFor({0}) = true")
    @MethodSource("suppressedDomainExceptions")
    void loggingIsSuppressedFor_domainException_returnsTrue(Throwable exception) {
        assertTrue(ExceptionUtils.loggingIsSuppressedFor(exception));
    }

    static Stream<RemoteException> suppressedRemoteExceptions() {
        return Stream.of(
            new RemoteException("org.chthonios.core.lang.BadRequestException",            "msg", "trace", "corr-1"),
            new RemoteException("org.chthonios.core.lang.UnauthenticatedAccessException", "msg", "trace", "corr-2"),
            new RemoteException("org.chthonios.core.lang.UnauthorisedAccessException",    "msg", "trace", "corr-3"),
            new RemoteException("org.chthonios.core.lang.ServiceUnavailableException",    "msg", "trace", "corr-4"),
            new RemoteException("org.chthonios.core.lang.ResourceNotFoundException",      "msg", "trace", "corr-5"),
            new RemoteException("org.chthonios.core.lang.InvalidCredentialException",     "msg", "trace", "corr-6"),
            new RemoteException("org.apache.camel.ExchangeTimedOutException",             "msg", "trace", "corr-7"),
                new RemoteException("org.chthonios.core.lang.ConflictException",          "msg", "trace", "corr-8")
        );
    }

    @ParameterizedTest(name = "loggingIsSuppressedFor(RemoteException[{0}]) = true")
    @MethodSource("suppressedRemoteExceptions")
    void loggingIsSuppressedFor_remoteException_suppressedNames_returnsTrue(RemoteException exception) {
        assertTrue(ExceptionUtils.loggingIsSuppressedFor((Throwable) exception));
    }

    static Stream<Throwable> notSuppressedExceptions() {
        return Stream.of(
            new RuntimeException("generic"),
            new IllegalArgumentException("iae"),
            new RemoteException("com.example.SomeOtherException", "msg", "trace", "corr-8")
        );
    }

    @ParameterizedTest(name = "loggingIsSuppressedFor({0}) = false")
    @MethodSource("notSuppressedExceptions")
    void loggingIsSuppressedFor_unknownException_returnsFalse(Throwable exception) {
        assertFalse(ExceptionUtils.loggingIsSuppressedFor(exception));
    }

    // ── loggingIsNotSuppressedFor ─────────────────────────────────────────────

    @ParameterizedTest(name = "loggingIsNotSuppressedFor(domain) = false")
    @MethodSource("suppressedDomainExceptions")
    void loggingIsNotSuppressedFor_domainException_returnsFalse(Throwable exception) {
        assertFalse(ExceptionUtils.loggingIsNotSuppressedFor(exception));
    }

    @ParameterizedTest(name = "loggingIsNotSuppressedFor(unknown) = true")
    @MethodSource("notSuppressedExceptions")
    void loggingIsNotSuppressedFor_unknownException_returnsTrue(Throwable exception) {
        assertTrue(ExceptionUtils.loggingIsNotSuppressedFor(exception));
    }

    // ── loggingIsSuppressedFor(RemoteException) overload ─────────────────────

    @ParameterizedTest(name = "loggingIsSuppressedFor(RemoteException direct) = true")
    @MethodSource("suppressedRemoteExceptions")
    void loggingIsSuppressedFor_remoteExceptionDirectOverload_returnsTrue(RemoteException exception) {
        assertTrue(ExceptionUtils.loggingIsSuppressedFor(exception));
    }
}
