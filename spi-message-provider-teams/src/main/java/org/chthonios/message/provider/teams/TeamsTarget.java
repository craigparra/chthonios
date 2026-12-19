package org.chthonios.message.provider.teams;

import java.util.regex.Pattern;

/** A Teams destination: a channel conversation, or a person's personal chat by Entra object ID. */
sealed interface TeamsTarget {
    Pattern CHANNEL_ID = Pattern.compile("[A-Za-z0-9:@._-]{1,200}");
    Pattern GUID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** A Teams channel. */
    record Channel(String id) implements TeamsTarget {
        @Override public String toString() { return "Channel"; }
    }

    /** A person, by their Entra object ID. */
    record User(String oid) implements TeamsTarget {
        @Override public String toString() { return "User"; }
    }

    /** Parse {@code channel:<id>} or {@code user:<oid>}. Messages are fixed and never echo the input. */
    static TeamsTarget parse(String to) {
        if (to != null) {
            if (to.startsWith("channel:") && CHANNEL_ID.matcher(to.substring(8)).matches()) {
                return new Channel(to.substring(8));
            }
            if (to.startsWith("user:") && GUID.matcher(to.substring(5)).matches()) {
                return new User(to.substring(5));
            }
        }
        throw new IllegalArgumentException("Expected a Teams channel or user target");
    }
}
