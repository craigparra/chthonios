package org.chthonios.user.link;

import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.Set;

/**
 * The built-in {@code owner} instance: the person who owns a service or privileged account. Administrators link it;
 * the external ID is the person's subject in the same realm.
 */
@Component
public class OwnerProvider implements LinkProvider {
    public static final String NAME = "owner";

    private final DirectoryService directory;

    /** Creates the provider, which takes a person's own addresses from the directory. */
    public OwnerProvider(DirectoryService directory) {
        this.directory = directory;
    }

    @Override public String name() { return NAME; }

    @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN); }

    /** Owners live in a realm, so a summary needs one: see {@link #summary(String, String)}. */
    @Override public JsonNode summary(String externalId) throws LinkUnavailableException {
        throw new LinkUnavailableException("An owner summary needs the realm");
    }

    /**
     * The owner's card fields from the realm's current snapshot. Never the anchor or the source.
     *
     * @throws LinkUnavailableException when the realm has no snapshot or the owner is not a person in it
     */
    public JsonNode summary(String realm, String externalId) throws LinkUnavailableException {
        var snapshot = directory.snapshot(realm).orElseThrow(() -> new LinkUnavailableException("No directory"));
        var p = snapshot.principal(externalId).filter(found -> found.kind() == PrincipalKind.PERSON)
                .orElseThrow(() -> new LinkUnavailableException("Unknown owner"));
        var card = JsonNodeFactory.instance.objectNode().put("subject", p.subject());
        put(card, "displayName", p.displayName());
        put(card, "email", p.email());
        put(card, "title", p.title());
        put(card, "department", p.department());
        put(card, "division", p.division());
        put(card, "company", p.company());
        put(card, "location", p.location());
        put(card, "phone", p.phone());
        put(card, "mobile", p.mobile());
        put(card, "manager", p.manager());
        return card;
    }

    private static void put(ObjectNode card, String field, String value) {
        if (value != null) card.put(field, value);
    }
}
