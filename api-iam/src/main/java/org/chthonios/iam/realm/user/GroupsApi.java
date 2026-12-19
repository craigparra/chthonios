package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.web.Refusal;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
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
@ApiResponse(responseCode = "400", description = "The request is malformed or asks for something that is not offered", content = @Content(schema = @Schema(implementation = Refusal.class)))
@ApiResponse(responseCode = "401", description = "The token is missing, invalid, expired or from another realm", content = @Content(schema = @Schema(implementation = Refusal.class)))
@ApiResponse(responseCode = "403", description = "The token is not for IAM or lacks the scope, or this kind of caller may not do this", content = @Content(schema = @Schema(implementation = Refusal.class)))
@RestController
@RequestMapping(IAM_API_PATH)
public class GroupsApi {

    /** The path of the endpoint within a realm. */
    public static final String PATH = "/groups";

    private static final String EVIDENCE = "evidence_id";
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
    @ApiResponse(responseCode = "404", description = "The realm has no such user", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "Groups of the caller or of a user", parameters = {
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"),
            @Parameter(name = EVIDENCE, in = ParameterIn.QUERY, description = "Verified sign-in reference for a service lookup"),
            @Parameter(name = SUBJECT, in = ParameterIn.QUERY, description = "Whose groups to list. The caller's when "
                    + "left out. Anyone else's need a token for IAM with the scope iam:groups")})
    @GetMapping(value = "/realms/{realm}" + PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public Groups groups(@Parameter(hidden = true) @RequestParam MultiValueMap<String, String> query) {
        Caller caller = Caller.current();
        List<String> named = query.getOrDefault(SUBJECT, List.of());
        List<String> references = query.getOrDefault(EVIDENCE, List.of());
        if (named.size() > 1 || references.size() > 1 || query.containsKey("evidence_exp")) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        boolean self = named.isEmpty() || caller.is(named.getFirst());
        if (!references.isEmpty() && (self || !caller.client() || references.getFirst() == null
                || references.getFirst().isBlank())) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        if (self) {
            return caller.client() ? new Groups(caller.subject(), List.of())
                    : of(caller.subject(), caller.groupLimit(), caller.evidenceId());
        }
        caller.require(audience, SCOPE);
        return of(named.getFirst(), null, references.isEmpty() ? null : references.getFirst());
    }

    private Groups of(String username, Set<String> limit, String evidenceId) {
        Realm realm = RealmContext.current();
        Set<String> all;
        String subject;
        if (evidenceId == null) {
            subject = realm.users().find(username).orElseThrow(() -> OAuthErrors.refused(OAuthErrors.USER_NOT_FOUND))
                    .username();
            all = groups.groups(realm, subject);
        } else {
            var record = groups.resolve(realm, username, evidenceId);
            subject = record.subject();
            all = groups.fromEvidence(realm, record);
        }
        return new Groups(subject, (limit == null ? all : GroupService.named(all, limit)).stream()
                .sorted().toList(), evidenceId);
    }

    /**
     * The groups of one user or client.
     *
     * @param subject whose they are
     * @param groups  their names, in order; empty for a registered client
     * @param evidenceId resolved version, omitted for local lookups
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Groups(String subject, List<String> groups, @JsonProperty(EVIDENCE) String evidenceId) {
        /** A local membership reply. */
        public Groups(String subject, List<String> groups) {
            this(subject, groups, null);
        }
    }
}
