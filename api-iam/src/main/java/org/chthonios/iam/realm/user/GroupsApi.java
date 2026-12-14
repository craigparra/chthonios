package org.chthonios.iam.realm.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Tells callers which groups they are in, and tells services which groups a user is in. Tokens never hold groups, so
 * this is where a service finds them.
 *
 * @since 1.0.0
 */
@Tag(name = "IAM realms")
@RestController
@RequestMapping(IAM_API_PATH)
public class GroupsApi {

    /** The path of the endpoint within a realm. */
    public static final String PATH = "/groups";

    private static final String SUBJECT = "subject";
    private static final String SCOPE = "iam:groups";

    private final GroupService groups;
    private final String audience;

    /**
     * @param groups   the finder of users' groups
     * @param audience IAM's own audience
     */
    public GroupsApi(GroupService groups, @Value(AUDIENCE_IAM) String audience) {
        this.groups = groups;
        this.audience = audience;
    }

    /**
     * Any valid token shows its own subject's groups, cut to the token's group limit. Someone else's need IAM's audience
     * and {@code iam:groups}, and are never cut.
     *
     * @param query the query parameters: {@code subject} is whose groups to list, the caller's when it is left out
     * @return the subject, as their source spells the name, and their groups in order
     */
    @Operation(summary = "Groups of the caller or of a user", parameters = {
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"),
            @Parameter(name = SUBJECT, in = ParameterIn.QUERY, description = "Whose groups to list. The caller's when "
                    + "left out. Anyone else's need a token for IAM with the scope iam:groups")})
    @GetMapping(value = "/realms/{realm}" + PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public Groups groups(@Parameter(hidden = true) @RequestParam MultiValueMap<String, String> query) {
        Caller caller = Caller.current();
        List<String> named = query.getOrDefault(SUBJECT, List.of());
        if (named.size() > 1) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        if (named.isEmpty() || caller.is(named.getFirst())) {
            return caller.client() ? new Groups(caller.subject(), List.of())
                    : of(caller.subject(), caller.groupLimit());
        }
        caller.require(audience, SCOPE);
        return of(named.getFirst(), null);
    }

    private Groups of(String username, Set<String> limit) {
        Realm realm = RealmContext.current();
        RealmUser user = realm.users().find(username)
                .orElseThrow(() -> OAuthErrors.refused(OAuthErrors.USER_NOT_FOUND));
        Set<String> all = groups.groups(realm, user.username());
        return new Groups(user.username(), (limit == null ? all : GroupService.named(all, limit)).stream()
                .sorted().toList());
    }

    /**
     * The groups of one user or client.
     *
     * @param subject whose they are
     * @param groups  their names, in order; empty for a registered client
     */
    public record Groups(String subject, List<String> groups) {
    }
}
