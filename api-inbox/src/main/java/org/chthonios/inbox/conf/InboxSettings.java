package org.chthonios.inbox.conf;

import org.chthonios.core.model.inbox.InboxTargets;
import org.chthonios.inbox.store.InboxKey;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Realm-local grants. No wildcard or case folding of IAM subjects. */
@ConfigurationProperties("chthonios.service.inbox")
public record InboxSettings(@DefaultValue("default") List<String> realms,
                            @DefaultValue("https://service-inbox-v1.dev.chthonios.org") String audience,
                            List<Named> named, List<Personal> personal) {
    /** Checks the settings and copies their lists. Refuses repeated inboxes. */
    public InboxSettings {
        realms = List.copyOf(realms);
        if (audience.isBlank()) throw new IllegalArgumentException("Missing inbox audience");
        named = named == null ? List.of() : List.copyOf(named);
        personal = personal == null ? List.of() : List.copyOf(personal);
        var keys = new HashSet<InboxKey>();
        for (var box : named) {
            if (!realms.contains(box.realm()) || !keys.add(box.key()))
                throw new IllegalArgumentException("Unknown realm or duplicate inbox");
        }
        for (var grant : personal) {
            if (!realms.contains(grant.realm())) throw new IllegalArgumentException("Unknown inbox realm");
        }
    }

    /** A shared inbox, with the subjects that may use it in each way. */
    public record Named(String realm, String name, Set<String> owners, Set<String> readers,
                        Set<String> acknowledgers, Set<String> senders) {
        /** Requires a valid inbox name and valid grants. */
        public Named {
            if (!InboxTargets.isNamed(name))
                throw new IllegalArgumentException("Invalid inbox name");
            owners = grants(owners);
            readers = grants(readers);
            acknowledgers = grants(acknowledgers);
            senders = clients(senders);
        }

        /** Returns the key of this inbox. */
        public InboxKey key() { return new InboxKey(realm, InboxKey.Kind.NAMED, name); }
        @Override public String toString() { return "InboxSettings.Named"; }
    }

    /** Who may deliver to personal inboxes in a realm, and which users have one. */
    public record Personal(String realm, Set<String> senders, Set<String> subjects, boolean allSubjects) {
        /** Requires valid users. Naming users together with {@code allSubjects} is refused. */
        public Personal {
            senders = clients(senders);
            subjects = grants(subjects);
            if (allSubjects && !subjects.isEmpty() || subjects.stream().anyMatch(s -> !isUser(s)))
                throw new IllegalArgumentException("Invalid personal inbox grant");
        }
        @Override public String toString() { return "InboxSettings.Personal"; }
    }

    /** Returns whether a subject is a user. */
    public static boolean isUser(String subject) {
        return InboxTargets.isUser(subject);
    }

    private static Set<String> clients(Set<String> values) {
        var subjects = grants(values);
        if (subjects.stream().anyMatch(s -> !s.startsWith("client:") || s.substring(7).isBlank()))
            throw new IllegalArgumentException("Inbox delivery requires a client subject");
        return subjects;
    }

    private static Set<String> grants(Set<String> values) {
        if (values == null) return Set.of();
        if (values.stream().anyMatch(String::isBlank)) throw new IllegalArgumentException("Invalid inbox grant");
        return Set.copyOf(values);
    }
}
