package org.chthonios.core.model.user;

import org.chthonios.core.conf.jackson.JacksonConf;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UserWireTest {
    private final JsonMapper mapper = new JacksonConf().objectMapper();
    private final Instant at = Instant.parse("2026-12-18T01:02:03Z");

    private String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    private <T> T read(String json, Class<T> type) {
        return mapper.readValue(json, type);
    }

    private UserCard card(String subject) {
        return new UserCard(subject, "Ada Lovelace", "ada@example.org", "Engineer", "Research", "Science",
                "Example", "London", "100", "200", "Charles");
    }

    @Test void roundTripWithoutAnchors() {
        UserCard card = card("ada");
        OrgNode tree = new OrgNode(card("boss"), List.of(new OrgNode(card, List.of())));
        UserProfile profile = new UserProfile("ada", "person", card, List.of("staff", "dev"),
                List.of(new SectionResult("directory", "ok", null), new SectionResult("mail", "failed", "timeout")),
                List.of(), List.of(), null, at, true);
        UserProfile serviceProfile = new UserProfile("svc", "service", null, List.of(),
                List.of(new SectionResult("directory", "unknown", null)), List.of(), List.of(), null, at, false);
        DirectoryPage page = new DirectoryPage(List.of(card), 1, at, false);
        DirectoryFacets facets = new DirectoryFacets(List.of("Research"), List.of("Science"), List.of("Example"),
                List.of("London"), at, true);

        assertEquals(card, read(write(card), UserCard.class));
        assertEquals(page, read(write(page), DirectoryPage.class));
        assertEquals(facets, read(write(facets), DirectoryFacets.class));
        assertEquals(tree, read(write(tree), OrgNode.class));
        assertEquals(profile, read(write(profile), UserProfile.class));
        assertEquals(serviceProfile, read(write(serviceProfile), UserProfile.class));

        assertFalse(write(card).contains("anchor"));
        assertFalse(write(profile).contains("anchor"));
        assertFalse(write(profile).contains("source"));
        assertFalse(write(serviceProfile).contains("\"card\""));
        assertFalse(write(new SectionResult("directory", "ok", null)).contains("error"));
        assertFalse(write(new UserCard("x", null, null, null, null, null, null, null, null, null, null))
                .contains("null"));
    }

    @Test void listsAreImmutableCopies() {
        List<UserCard> cards = new ArrayList<>(List.of(card("ada")));
        DirectoryPage page = new DirectoryPage(cards, 1, at, false);
        cards.clear();
        assertEquals(1, page.cards().size());
        assertThrows(UnsupportedOperationException.class, () -> page.cards().add(card("x")));
        assertThrows(UnsupportedOperationException.class,
                () -> new OrgNode(card("a"), new ArrayList<>()).reports().add(null));
    }

    @Test void linksRoundTripAndAbsentListsAreEmpty() {
        var summary = mapper.createObjectNode().put("username", "ada");
        var body = mapper.createObjectNode();
        body.set("summary", summary);
        var owner = new LinkView("owner", "admin", "verified", at, mapper.createObjectNode().put("subject", "bob"));
        UserProfile profile = new UserProfile("svc", "service", null, List.of(),
                List.of(new SectionResult("gitlab", "ok", null, body), new SectionResult("owner", "ok", null)),
                List.of(new LinkView("gitlab", "admin", "verified", at, summary),
                        new LinkView("jira", "oauth", "suspended", at, null)),
                List.of(new LinkMatch("gitlab", "101", summary)), owner, at, false);

        UserProfile read = read(write(profile), UserProfile.class);
        assertEquals(profile, read);
        assertEquals("unverified", read.unverified().getFirst().label());
        assertEquals("ada", read.sections().getFirst().body().get("summary").get("username").stringValue());
        assertNull(read.links().get(1).summary());
        assertFalse(write(new LinkView("jira", "oauth", "suspended", at, null)).contains("summary"));
        assertFalse(write(new SectionResult("directory", "ok", null)).contains("body"));
        assertFalse(profile.toString().contains("101"));
        assertFalse(profile.toString().contains("ada"));

        UserProfile older = read("{\"subject\":\"ada\",\"kind\":\"person\",\"groups\":[],"
                + "\"sections\":[{\"name\":\"directory\",\"status\":\"ok\"}],\"stale\":false}", UserProfile.class);
        assertTrue(older.links().isEmpty());
        assertTrue(older.unverified().isEmpty());
        assertNull(older.owner());
        assertNull(older.sections().getFirst().body());
        assertEquals("unverified", new LinkMatch("gitlab", "101", summary, null).label());
    }
}
