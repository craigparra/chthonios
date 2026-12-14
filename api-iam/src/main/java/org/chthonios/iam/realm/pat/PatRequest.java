package org.chthonios.iam.realm.pat;

import java.util.List;

/**
 * What a user asks of a new personal access token.
 *
 * @param name     what the user calls it
 * @param audience the audiences it is for
 * @param scope    the scopes it holds, or null for all that the calling token holds for those audiences and that are
 *                 granted under the limit on groups
 * @param groups   the only groups it may show and have scopes through, or null for no limit beyond the calling
 *                 token's. An empty list means no groups
 * @param expires  when it stops working, in epoch milliseconds, or null for as long as an access token lasts, and no
 *                 longer than the PAT that makes it
 * @since 1.0.0
 */
public record PatRequest(String name, List<String> audience, List<String> scope, List<String> groups, Long expires) {
}
