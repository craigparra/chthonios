package org.chthonios.user.spi.link;

import org.chthonios.user.spi.SourcePrincipal;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** One named link instance: a place where a user can hold an external account. */
public interface LinkProvider {
    String name();

    /** The ways an account here can be linked. */
    Set<LinkMethod> methods();

    /** A display summary of the external account. */
    JsonNode summary(String externalId) throws LinkUnavailableException;

    /** Accounts that appear to belong to the principal, for {@link LinkMethod#ATTRIBUTE} linking. */
    default List<LinkCandidate> match(SourcePrincipal principal) throws LinkUnavailableException {
        return List.of();
    }

    /** Where messages for the account go, when the provider can deliver to it. */
    default Optional<DeliveryAddress> address(String externalId) { return Optional.empty(); }

    /** The OAuth flow, when {@link LinkMethod#OAUTH} is supported. */
    default Optional<OAuthConnect> oauth() { return Optional.empty(); }
}
