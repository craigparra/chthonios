package org.chthonios.core.model.inbox;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InboxTargetsTest {
    @Test void bareNamesExcludeAddressPrefixesAndLeadingDots() {
        for (String name : List.of("me", "Alice", "9-dev", "_a.B", "-ops")) {
            assertTrue(InboxTargets.isNamed(name));
        }
        assertFalse(InboxTargets.isNamed(null));
        for (String name : List.of("", ".ops", "ops/team", "ops team", "operations\n", "user:Alice", "named:me")) {
            assertFalse(InboxTargets.isNamed(name));
        }
    }

    @Test void personalSubjectsPermitUnicodeAndInternalSpacesButNeverRealmQualifiersOrControls() {
        for (String subject : List.of("Alice", "Alice Smith", "Zoë", "alice@example.org")) {
            assertTrue(InboxTargets.isUser(subject));
        }
        assertFalse(InboxTargets.isUser(null));
        for (String subject : List.of("", " ", " Alice", "Alice\u2003", "user:Alice", "west:Alice",
                "Al\tice", "Al\u007fice")) {
            assertFalse(InboxTargets.isUser(subject));
        }
    }
}
