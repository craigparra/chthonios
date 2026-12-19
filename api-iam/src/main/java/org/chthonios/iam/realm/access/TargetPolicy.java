package org.chthonios.iam.realm.access;

import org.chthonios.iam.realm.ShippedGrants;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.chthonios.iam.realm.web.OAuthErrors.INVALID_TARGET;
import static org.chthonios.iam.realm.web.OAuthErrors.refused;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_SCOPE;

/**
 * Keeps grants separate until a credential has at most one IAC audience.
 *
 * @since 1.0.0
 */
public final class TargetPolicy {

    private final String iam;
    private final Set<String> iac;

    /**
     * @param shipped the original IAM and IAC audiences
     * @param registered the enabled IAC audiences, which may omit the original installation
     */
    public TargetPolicy(ShippedGrants shipped, Set<String> registered) {
        Set<String> all = new HashSet<>(registered);
        all.add(shipped.iacAudience());
        iam = shipped.iamAudience();
        iac = Set.copyOf(all);
        if (iac.contains(iam)) {
            throw new IllegalStateException("chthonios.service.iam.audience must be distinct from IAC audiences");
        }
    }

    /**
     * @param audience the audience of a grant
     * @param scopes its scopes
     * @return whether every reserved scope belongs to that audience
     */
    public boolean validGrant(String audience, Collection<String> scopes) {
        return scopes.stream().allMatch(scope -> applies(audience, scope));
    }

    /**
     * @param audiences a client's allowed audiences
     * @param scopes its flat scope ceiling, shared by applications with the same namespace
     * @return whether each reserved scope has a corresponding audience
     */
    public boolean validClient(Collection<String> audiences, Collection<String> scopes) {
        return scopes.stream().allMatch(scope -> audiences.stream().anyMatch(audience -> applies(audience, scope)));
    }

    /** Returns whether every scope belongs to its audience. */
    boolean validGrants(Map<String, Set<String>> grants) {
        return grants.entrySet().stream().allMatch(entry -> validGrant(entry.getKey(), entry.getValue()));
    }

    private boolean applies(String audience, String scope) {
        // A JWT serializes these as a space-separated list. One stored value must stay one scope.
        if (scope.isEmpty() || scope.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        if (scope.startsWith("iam:")) {
            return iam.equals(audience);
        }
        return !scope.startsWith("iac:") || iac.contains(audience);
    }

    /** Returns the scopes that a client may request for each of its audiences. */
    Map<String, Set<String>> clientGrants(RealmClient client) {
        if (!validClient(client.audiences(), client.scopes())) {
            throw refused(INVALID_SCOPE);
        }
        Map<String, Set<String>> grants = new LinkedHashMap<>();
        for (String audience : client.audiences()) {
            Set<String> scopes = new HashSet<>(client.scopes());
            scopes.removeIf(scope -> !applies(audience, scope));
            grants.put(audience, scopes);
        }
        return grants;
    }

    /**
     * @param audience an audience
     * @return whether it is IAM's or an IAC audience, whose scopes are reserved
     */
    public boolean reserved(String audience) {
        return iam.equals(audience) || iac.contains(audience);
    }

    /**
     * @param audiences distinct audiences of a credential or request
     * @return whether several application targets conflict
     */
    public boolean ambiguous(Set<String> audiences) {
        return audiences.stream().filter(iac::contains).limit(2).count() > 1;
    }

    /**
     * @param granted the scopes for each audience after any client limits
     * @param resources the requested audiences, empty for all
     * @param scopes the requested scopes, empty for all
     * @return the allowed audiences and scopes
     * @throws OAuth2AuthenticationException for conflicting targets or no matching grants
     */
    public Access select(Map<String, Set<String>> granted, Set<String> resources, Set<String> scopes) {
        if (ambiguous(resources.isEmpty() ? granted.keySet() : resources)) {
            throw refused(INVALID_TARGET);
        }
        if (!validGrants(granted)) {
            throw refused(INVALID_SCOPE);
        }
        Map<String, Set<String>> left = new LinkedHashMap<>(granted);
        if (!resources.isEmpty()) {
            left.keySet().retainAll(resources);
            if (left.isEmpty()) {
                throw refused(INVALID_TARGET);
            }
        }
        if (!scopes.isEmpty()) {
            Map<String, Set<String>> asked = new LinkedHashMap<>();
            left.forEach((audience, given) -> {
                Set<String> both = new HashSet<>(given);
                both.retainAll(scopes);
                if (!both.isEmpty()) {
                    asked.put(audience, both);
                }
            });
            left = asked;
        }
        if (left.isEmpty()) {
            throw refused(INVALID_SCOPE);
        }
        Set<String> allScopes = new HashSet<>();
        left.values().forEach(allScopes::addAll);
        return new Access(left.keySet(), allScopes);
    }
}
