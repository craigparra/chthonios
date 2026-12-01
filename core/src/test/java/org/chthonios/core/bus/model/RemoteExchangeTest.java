package org.chthonios.core.bus.model;

import org.chthonios.core.model.RemoteExchange;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.PROFILE_UNIT_TEST;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles(PROFILE_UNIT_TEST)
class RemoteExchangeTest {

    // ── isEmpty / isNotEmpty ─────────────────────────────────────────────────

    @Test
    void isEmpty_nullBody_returnsTrue() {
        RemoteExchange<String> exchange = new RemoteExchange<>();
        assertTrue(exchange.isEmpty());
    }

    @Test
    void isEmpty_emptyStringBody_returnsTrue() {
        RemoteExchange<String> exchange = new RemoteExchange<>("");
        assertTrue(exchange.isEmpty());
    }

    @Test
    void isEmpty_emptyCollection_returnsTrue() {
        RemoteExchange<List<String>> exchange = new RemoteExchange<>(List.of());
        assertTrue(exchange.isEmpty());
    }

    @Test
    void isEmpty_nonEmptyStringBody_returnsFalse() {
        RemoteExchange<String> exchange = new RemoteExchange<>("hello");
        assertFalse(exchange.isEmpty());
    }

    @Test
    void isEmpty_nonEmptyCollection_returnsFalse() {
        RemoteExchange<List<String>> exchange = new RemoteExchange<>(List.of("item"));
        assertFalse(exchange.isEmpty());
    }

    @Test
    void isNotEmpty_nonNullBody_returnsTrue() {
        RemoteExchange<String> exchange = new RemoteExchange<>("value");
        assertTrue(exchange.isNotEmpty());
    }

    // ── generic typing ───────────────────────────────────────────────────────

    @Test
    void genericType_string_roundTrips() {
        RemoteExchange<String> exchange = new RemoteExchange<>();
        exchange.setBody("hello");
        assertEquals("hello", exchange.getBody());
    }

    @Test
    void genericType_listOfStrings_roundTrips() {
        var list = List.of("a", "b", "c");
        RemoteExchange<List<String>> exchange = new RemoteExchange<>(list);
        assertEquals(list, exchange.getBody());
    }

    @Test
    void genericType_mapBody_roundTrips() {
        var map = Map.of("key", "val");
        RemoteExchange<Map<String, String>> exchange = new RemoteExchange<>(map);
        assertEquals(map, exchange.getBody());
    }

    // ── header CRUD ──────────────────────────────────────────────────────────

    @Test
    void setHeader_andGetHeader_roundTrips() {
        RemoteExchange<String> exchange = new RemoteExchange<>();
        exchange.setHeader("x-foo", "bar");
        assertEquals("bar", exchange.getHeader("x-foo"));
    }

    @Test
    void removeHeader_returnsPreviousValue_andHeaderIsGone() {
        RemoteExchange<String> exchange = new RemoteExchange<>();
        exchange.setHeader("x-foo", "bar");
        String removed = exchange.removeHeader("x-foo");
        assertEquals("bar", removed);
        assertNull(exchange.getHeader("x-foo"));
    }

    @Test
    void getHeader_absentKey_returnsNull() {
        RemoteExchange<String> exchange = new RemoteExchange<>();
        assertNull(exchange.getHeader("x-missing"));
    }

    // ── getHeaders lazy initialization ───────────────────────────────────────

    @Test
    void getHeaders_whenNull_initializesEmptyMap() {
        RemoteExchange<String> exchange = new RemoteExchange<>();
        // headers field is null initially — getHeaders should lazily initialise it
        Map<String, String> headers = exchange.getHeaders();
        assertNotNull(headers);
        assertTrue(headers.isEmpty());
    }

    @Test
    void setHeaders_replacesEntireHeaderMap() {
        RemoteExchange<String> exchange = new RemoteExchange<>();
        exchange.setHeader("old", "value");
        exchange.setHeaders(Map.of("new", "fresh"));
        assertNull(exchange.getHeader("old"));
        assertEquals("fresh", exchange.getHeader("new"));
    }
}
