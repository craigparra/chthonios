package org.chthonios.core.model.user;

import org.chthonios.core.conf.jackson.JacksonConf;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ResolveWireTest {
    private final JsonMapper mapper = new JacksonConf().objectMapper();
    private final Instant at = Instant.parse("2026-12-18T01:02:03Z");

    @Test void roundTrip() {
        var request = new ResolveRequest(List.of("alice"), List.of(new GroupSelector("all-staff", false),
                new GroupSelector("team", true)), "deploy/failed");
        assertEquals(request, mapper.readValue(mapper.writeValueAsString(request), ResolveRequest.class));

        var addresses = new Addresses(List.of("alice@corp.test"), List.of("+61400000000"),
                List.of(new ImTarget("chat", "U-alice")), List.of("user:alice"));
        var reply = new ResolveReply(
                List.of(new Recipient("alice", "user", addresses,
                                new TypePreference(List.of(new ChannelChoice("im", "chat")), false), true),
                        new Recipient("frank", "group:team", new Addresses(null, null, null, List.of("user:frank")),
                                null, false)),
                List.of(new GroupChannel("all-staff", "mail", null, "all@corp.test")),
                List.of(new Refusal("huge", Refusal.TOO_MANY_MEMBERS)), at, true);
        String json = mapper.writeValueAsString(reply);
        assertEquals(reply, mapper.readValue(json, ResolveReply.class));
        // A recipient with no preference for the type carries none.
        assertEquals(1, json.split("\"preference\"", -1).length - 1, json);
        // Whether every IM lookup answered travels for every recipient, false included.
        assertTrue(json.contains("\"imComplete\":true"), json);
        assertTrue(json.contains("\"imComplete\":false"), json);
    }

    @Test void absentFieldsAreEmpty() {
        var request = mapper.readValue("{}", ResolveRequest.class);
        assertTrue(request.users().isEmpty());
        assertTrue(request.groups().isEmpty());
        assertNull(request.type());
        assertFalse(mapper.readValue("{\"name\":\"team\"}", GroupSelector.class).expand());

        var addresses = mapper.readValue("{}", Addresses.class);
        assertTrue(addresses.mail().isEmpty() && addresses.sms().isEmpty() && addresses.im().isEmpty()
                && addresses.inbox().isEmpty());
        var reply = mapper.readValue("{\"stale\":false}", ResolveReply.class);
        assertTrue(reply.recipients().isEmpty() && reply.channels().isEmpty() && reply.refused().isEmpty());
        // A recipient that does not say its IM lookups all answered is taken as incomplete.
        assertFalse(mapper.readValue("{\"subject\":\"alice\",\"via\":\"user\"}", Recipient.class).imComplete());
    }

    @Test void requestKeepsMissingNamesForTheServiceToRefuse() {
        // The service refuses a null name with a fixed message, so the record must not throw first.
        var users = new ArrayList<String>(Arrays.asList("alice", null));
        var request = new ResolveRequest(users, Arrays.asList((GroupSelector) null), null);
        users.clear();
        assertEquals(Arrays.asList("alice", null), request.users());
        assertThrows(UnsupportedOperationException.class, () -> request.users().add("x"));
        assertEquals(1, request.groups().size());
    }

    @Test void stringsCarryNoAddresses() {
        var addresses = new Addresses(List.of("alice@corp.test"), List.of("+61400000000"),
                List.of(new ImTarget("chat", "U-alice")), List.of("user:alice"));
        var recipient = new Recipient("alice", "user", addresses, null, true);
        for (String text : List.of(addresses.toString(), new ImTarget("chat", "U-alice").toString(),
                recipient.toString())) {
            assertFalse(text.contains("alice"), text);
            assertFalse(text.contains("+614"), text);
        }
    }
}
