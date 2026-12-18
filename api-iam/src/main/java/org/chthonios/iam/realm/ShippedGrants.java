package org.chthonios.iam.realm;

import org.chthonios.iam.realm.RealmProperties.GrantSettings;
import org.chthonios.iam.realm.user.GroupService;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What every user of the default realm is granted unless its settings hold grants of their own. Personal access tokens
 * made before realms existed hold no scopes, so they get these for their audiences.
 *
 * @param iamAudience the audience of IAM
 * @param iacAudience the audience of IAC
 * @param userAudience the audience of the user directory, where every user may read their own profile
 * @since 1.0.0
 */
public record ShippedGrants(String iamAudience, String iacAudience, String userAudience) {

    /**
     * @return the grants
     */
    public List<GrantSettings> all() {
        return List.of(new GrantSettings(null, GroupService.AUTHENTICATED, iamAudience, Set.of("iam:tokens")),
                new GrantSettings(null, GroupService.AUTHENTICATED, iacAudience, Set.of("iac:read", "iac:write")),
                new GrantSettings(null, GroupService.AUTHENTICATED, userAudience, Set.of("user:self")));
    }

    /**
     * @param audience an audience
     * @return the scopes shipped for it; empty when none are
     */
    public Set<String> scopes(String audience) {
        return all().stream().filter(grant -> grant.audience().equals(audience))
                .flatMap(grant -> grant.scopes().stream()).collect(Collectors.toUnmodifiableSet());
    }
}
