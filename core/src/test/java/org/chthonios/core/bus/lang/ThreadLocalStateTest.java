package org.chthonios.core.bus.lang;

import org.chthonios.core.lang.ThreadLocalState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles(PROFILE_IN_MEMORY)
class ThreadLocalStateTest {

    @AfterEach
    void cleanup() {
        ThreadLocalState.clear();
    }

    @Test
    void putAndGet_correlationId_roundTrips() {
        ThreadLocalState.putCorrelationId("corr-123");
        assertEquals("corr-123", ThreadLocalState.getCorrelationId());
    }

    @Test
    void hasCorrelationId_afterPut_returnsTrue() {
        ThreadLocalState.putCorrelationId("corr-456");
        assertTrue(ThreadLocalState.hasCorrelationId());
    }

    @Test
    void hasCorrelationId_beforeAnyPut_returnsFalse() {
        assertFalse(ThreadLocalState.hasCorrelationId());
    }

    @Test
    void getCorrelationId_whenEmpty_returnsNull() {
        assertNull(ThreadLocalState.getCorrelationId());
    }

    @Test
    void clear_removesCorrelationId() {
        ThreadLocalState.putCorrelationId("corr-789");
        ThreadLocalState.clear();
        assertNull(ThreadLocalState.getCorrelationId());
        assertFalse(ThreadLocalState.hasCorrelationId());
    }
}
