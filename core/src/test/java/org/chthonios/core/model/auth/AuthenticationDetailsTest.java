package org.chthonios.core.model.auth;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthenticationDetailsTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void namesOutsideDefaultAreQualified() {
        var bob = new AuthenticationDetails("partners", "bob", List.of("a"), List.of("read"), null, List.of(), 1);
        assertEquals("partners:bob", bob.name());
        assertTrue(bob.has("read"));
        assertFalse(bob.has("write"));
        assertEquals(bob, mapper.readValue(mapper.writeValueAsString(bob), AuthenticationDetails.class));
    }

    @Test
    void readsDetailsWrittenByThePreviousRelease() {
        var bob = mapper.readValue("""
                {"subject":"bob","audience":["a"],"roles":["Users"],"expires":1234}
                """, AuthenticationDetails.class);
        assertEquals("default", bob.realm());
        assertEquals("bob", bob.name());
        assertEquals(List.of("iac:read", "iac:write"), bob.scopes());
        assertEquals(List.of("Users"), bob.groupLimit());
        assertTrue(bob.roles().isEmpty());
        assertEquals(bob, mapper.readValue(mapper.writeValueAsString(bob), AuthenticationDetails.class));
    }
}
