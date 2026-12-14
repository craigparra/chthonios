package org.chthonios.iam.realm.pat;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * A personal access token as its owner sees it. In JSON, {@code token} and {@code groups} are left out when null.
 *
 * @param id       what the owner revokes it by
 * @param name     what the owner calls it
 * @param token    the token itself, only in the reply that issues it; otherwise null
 * @param audience the audiences it is for
 * @param scope    the scopes it holds; what it can do now may be less, because its owner's grants may have changed
 * @param groups   the only groups it may show and use, or null for no limit. An empty list means no groups
 * @param expires  effective deadline in epoch milliseconds, capped by any parent PAT and membership evidence
 * @since 1.0.0
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Pat(String id, String name, String token, List<String> audience, List<String> scope,
                  List<String> groups, long expires) {

    /** Leaves the token out, so logging this cannot leak it. */
    @Override
    public String toString() {
        return "Pat[id=" + id + ", name=" + name + ", audience=" + audience + ", scope=" + scope + ", groups=" + groups
                + ", expires=" + expires + "]";
    }
}
