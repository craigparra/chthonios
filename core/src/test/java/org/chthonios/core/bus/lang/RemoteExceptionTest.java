package org.chthonios.core.bus.lang;

import org.chthonios.core.lang.RemoteException;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles(PROFILE_UNIT_TEST)
class RemoteExceptionTest {

    @Test
    void constructor_withMessage_setsMessageAndGetters() {
        var ex = new RemoteException(
            "com.example.SomeException",
            "Something went wrong",
            "at com.example.SomeException(SomeException.java:42)",
            "corr-001"
        );

        assertEquals("Something went wrong", ex.getMessage());
        assertEquals("com.example.SomeException", ex.getRemoteExceptionName());
        assertEquals("at com.example.SomeException(SomeException.java:42)", ex.getRemoteStackTrace());
        assertEquals("corr-001", ex.getRemoteCorrelationId());
    }

    @Test
    void constructor_withNullMessage_fallsBackToDefaultMessage() {
        var ex = new RemoteException("com.example.SomeException", null, "trace", "corr-002");
        assertEquals("No exception message provided, see trace.", ex.getMessage());
    }

    @Test
    void constructor_withEmptyMessage_fallsBackToDefaultMessage() {
        var ex = new RemoteException("com.example.SomeException", "", "trace", "corr-003");
        assertEquals("No exception message provided, see trace.", ex.getMessage());
    }

    @Test
    void remoteException_isChecked_extendsException() {
        var ex = new RemoteException("com.example.Ex", "msg", "trace", "corr-004");
        assertInstanceOf(Exception.class, ex);
    }

    @Test
    void getters_returnExactConstructorValues() {
        var ex = new RemoteException("com.example.Foo", "detail", "stack trace here", "corr-005");
        assertEquals("com.example.Foo", ex.getRemoteExceptionName());
        assertEquals("stack trace here", ex.getRemoteStackTrace());
        assertEquals("corr-005",         ex.getRemoteCorrelationId());
    }
}
