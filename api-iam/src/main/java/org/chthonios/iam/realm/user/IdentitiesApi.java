package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.web.Refusal;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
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

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Tells services which Microsoft Entra object IDs a realm subject signed in with, so they can address the person in
 * Microsoft 365. Only links through Entra providers are listed.
 *
 * @since 1.0.0
 */
@Tag(name = "IAM realms")
@ApiResponse(responseCode = "400", description = "The request is malformed or asks for something that is not offered", content = @Content(schema = @Schema(implementation = Refusal.class)))
@ApiResponse(responseCode = "401", description = "The token is missing, invalid, expired or from another realm", content = @Content(schema = @Schema(implementation = Refusal.class)))
@ApiResponse(responseCode = "403", description = "The token is not for IAM or lacks the scope, or this kind of caller may not do this", content = @Content(schema = @Schema(implementation = Refusal.class)))
@RestController
@RequestMapping(IAM_API_PATH)
public class IdentitiesApi {

    /** The path of the endpoint within a realm. */
    public static final String PATH = "/identities";

    private static final String SUBJECT = "subject";
    private static final String PROVIDER = "provider";
    private static final String SCOPE = "iam:identities";
    private static final String EVERYONE = "iam:directory";

    private final ExternalIdentities identities;
    private final String audience;

    /**
     * @param identities the realm's external links
     * @param audience   IAM's own audience
     */
    public IdentitiesApi(ExternalIdentities identities, @Value(AUDIENCE_IAM) String audience) {
        this.identities = identities;
        this.audience = audience;
    }

    /**
     * Needs IAM's audience and {@code iam:identities}. Listing everyone also needs {@code iam:directory}, so that a
     * client trusted to look up the people it already knows cannot list the rest.
     *
     * @param query the query parameters: either {@code subject}, once, is whose links to list, or {@code provider},
     *              once, is the Entra provider whose every link to list
     * @return for {@code subject}, the subject's links through Entra providers that have an object ID, empty when
     *         there are none; for {@code provider}, each subject linked through it and their object ID. A provider
     *         that is not an enabled Entra provider of the realm is refused rather than answered with an empty list,
     *         which would read as everyone having left
     */
    @ApiResponse(responseCode = "200", description = "A user's Entra accounts, or the subjects of one provider",
            content = @Content(array = @ArraySchema(schema = @Schema(
                    oneOf = {ExternalIdentities.EntraIdentity.class, ExternalIdentities.EntraSubject.class}))))
    @Operation(summary = "Entra object IDs of a user, or of everyone linked through a provider",
            description = "Give either subject or provider. Listing by provider also needs the scope iam:directory",
            parameters = {
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"),
            @Parameter(name = SUBJECT, in = ParameterIn.QUERY,
                    description = "The realm subject, exactly as tokens name it"),
            @Parameter(name = PROVIDER, in = ParameterIn.QUERY,
                    description = "The name of an enabled Microsoft Entra provider of the realm")})
    @GetMapping(value = "/realms/{realm}" + PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public List<?> identities(@Parameter(hidden = true) @RequestParam MultiValueMap<String, String> query) {
        Caller.current().require(audience, SCOPE);
        String realm = RealmContext.current().name();
        if (query.containsKey(PROVIDER)) {
            Caller.current().require(audience, EVERYONE);
            if (query.containsKey(SUBJECT)) {
                throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
            }
            return identities.entraSubjects(realm, once(query, PROVIDER))
                    .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST));
        }
        return identities.entra(realm, once(query, SUBJECT));
    }

    private static String once(MultiValueMap<String, String> query, String name) {
        List<String> named = query.getOrDefault(name, List.of());
        if (named.size() != 1 || named.getFirst() == null || named.getFirst().isBlank()) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        return named.getFirst();
    }
}
