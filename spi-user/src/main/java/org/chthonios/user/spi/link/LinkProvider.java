package org.chthonios.user.spi.link;

import org.chthonios.user.spi.SourcePrincipal;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** One named link instance: a place where a user can hold an external account. */
public interface LinkProvider {
    /** Returns the name of this provider instance. */
    String name();

    /** The ways an account here can be linked. */
    Set<LinkMethod> methods();

    /** The longest external ID the default {@link #canonical} accepts. */
    int MAX_EXTERNAL_ID = 255;

    /**
     * The one spelling under which an external ID is stored, so that two spellings of one account cannot be linked
     * to two subjects. Administrator and OAuth links store what this returns. The default refuses a blank ID, one
     * with leading or trailing whitespace or any control character, and one longer than {@value #MAX_EXTERNAL_ID}
     * characters; it returns any other ID unchanged. A provider whose IDs have a stricter form overrides it.
     *
     * @throws IllegalArgumentException the ID is not one this provider issues; the message never contains it
     */
    default String canonical(String externalId) {
        if (externalId == null || externalId.isBlank() || externalId.length() > MAX_EXTERNAL_ID
                || !externalId.equals(externalId.strip())
                || externalId.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid external ID");
        }
        return externalId;
    }

    /** A display summary of the external account. */
    JsonNode summary(String externalId) throws LinkUnavailableException;

    /**
     * Accounts that appear to belong to the principal, as unverified suggestions for a profile. Nothing is linked
     * from them, and they may rest on weak evidence such as an email address. {@link LinkMethod#ATTRIBUTE} linking
     * uses {@link #attribute} instead.
     */
    default List<LinkCandidate> match(SourcePrincipal principal) throws LinkUnavailableException {
        return List.of();
    }

    /**
     * The external ID of the subject's own account that the identity provider vouches for, for
     * {@link LinkMethod#ATTRIBUTE} linking, or empty when it vouches for none. It must be a stable identifier, never
     * an email address.
     *
     * @param subject the realm subject, spelt as tokens name it
     * @throws LinkUnavailableException the identity provider could not be asked, so nothing is known
     */
    default Optional<String> attribute(String realm, String subject) throws LinkUnavailableException {
        return Optional.empty();
    }

    /** Where messages for the account go, when the provider can deliver to it. */
    default Optional<DeliveryAddress> address(String externalId) { return Optional.empty(); }

    /**
     * The delivery address for a group channel the provider can post to, identified by the provider's own channel
     * identifier. Must not make remote calls. Returns empty when the provider cannot deliver to groups or the target
     * is not one of its channel identifiers.
     */
    default Optional<DeliveryAddress> channel(String target) { return Optional.empty(); }

    /** The OAuth flow, when {@link LinkMethod#OAUTH} is supported. */
    default Optional<OAuthConnect> oauth() { return Optional.empty(); }
}
