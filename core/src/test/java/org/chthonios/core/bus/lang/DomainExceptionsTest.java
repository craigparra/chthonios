package org.chthonios.core.bus.lang;

import org.chthonios.core.lang.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.ActiveProfiles;

import java.util.stream.Stream;

import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles(PROFILE_UNIT_TEST)
class DomainExceptionsTest {

    record ExceptionCase(String name, Exception noArgInstance, Exception msgInstance) {}

    static Stream<ExceptionCase> allDomainExceptions() {
        return Stream.of(
            new ExceptionCase("BadRequestException",
                new BadRequestException(),
                new BadRequestException("bad request detail")),
            new ExceptionCase("InvalidCredentialException",
                new InvalidCredentialException(),
                new InvalidCredentialException("invalid credential detail")),
            new ExceptionCase("ResourceNotFoundException",
                new ResourceNotFoundException(),
                new ResourceNotFoundException("resource not found detail")),
            new ExceptionCase("ServiceUnavailableException",
                new ServiceUnavailableException(),
                new ServiceUnavailableException("service unavailable detail")),
            new ExceptionCase("UnauthenticatedAccessException",
                new UnauthenticatedAccessException(),
                new UnauthenticatedAccessException("unauthenticated access detail")),
            new ExceptionCase("UnauthorisedAccessException",
                new UnauthorisedAccessException(),
                new UnauthorisedAccessException("unauthorised access detail"))
        );
    }

    @ParameterizedTest(name = "{0} extends Exception (checked)")
    @MethodSource("allDomainExceptions")
    void domainException_isChecked_extendsException(ExceptionCase ec) {
        assertInstanceOf(Exception.class, ec.noArgInstance(),
            ec.name() + " should extend java.lang.Exception (checked)");
    }

    @ParameterizedTest(name = "{0} no-arg constructor instantiates without error")
    @MethodSource("allDomainExceptions")
    void domainException_noArgConstructor_instantiatesSuccessfully(ExceptionCase ec) {
        assertNotNull(ec.noArgInstance());
    }

    @ParameterizedTest(name = "{0} message constructor propagates message")
    @MethodSource("allDomainExceptions")
    void domainException_messageConstructor_propagatesMessage(ExceptionCase ec) {
        String expectedMessage = ec.name().toLowerCase().replace("exception", "") + " detail";
        assertTrue(ec.msgInstance().getMessage().endsWith("detail"),
            ec.name() + " message should propagate: " + ec.msgInstance().getMessage());
    }

    @ParameterizedTest(name = "{0} does NOT extend RuntimeException")
    @MethodSource("allDomainExceptions")
    void domainException_doesNotExtendRuntimeException(ExceptionCase ec) {
        assertFalse(ec.noArgInstance() instanceof RuntimeException,
            ec.name() + " must not extend RuntimeException");
    }
}
