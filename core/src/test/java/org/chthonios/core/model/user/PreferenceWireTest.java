package org.chthonios.core.model.user;

import org.chthonios.core.conf.jackson.JacksonConf;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreferenceWireTest {
    private final JsonMapper mapper = new JacksonConf().objectMapper();

    @Test void roundTripOmitsAbsentProvider() {
        var preferences = new UserPreferences(Map.of("deploy/failed", new TypePreference(
                List.of(new ChannelChoice("im", "slack-corp"), new ChannelChoice("mail", null)), false)), 3);
        String json = mapper.writeValueAsString(preferences);
        assertTrue(json.contains("\"provider\":\"slack-corp\""), json);
        assertEquals(1, json.split("\"provider\"", -1).length - 1, json);
        assertEquals(preferences, mapper.readValue(json, UserPreferences.class));
    }

    @Test void absentListsAndMapsAreEmpty() {
        var empty = mapper.readValue("{}", UserPreferences.class);
        assertTrue(empty.types().isEmpty());
        assertEquals(0, empty.version());

        var type = mapper.readValue("{\"types\":{\"build/*\":{}}}", UserPreferences.class).types().get("build/*");
        assertTrue(type.channels().isEmpty());
        assertFalse(type.optOut());
        assertNull(mapper.readValue("{\"transport\":\"mail\"}", ChannelChoice.class).provider());
        assertTrue(new UserPreferences(null, 0).types().isEmpty());
        assertTrue(new TypePreference(null, true).channels().isEmpty());
    }
}
