package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.web.Refusal;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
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
    private static final String SCOPE = "iam:identities";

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
     * Needs IAM's audience and {@code iam:identities}.
     *
     * @param query the query parameters: {@code subject}, once, is whose links to list
     * @return the subject's links through Entra providers that have an object ID, empty when there are none
     */
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "Entra object IDs of a user", parameters = {
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"),
            @Parameter(name = SUBJECT, in = ParameterIn.QUERY, required = true,
                    description = "The realm subject, exactly as tokens name it")})
    @GetMapping(value = "/realms/{realm}" + PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public List<ExternalIdentities.EntraIdentity> identities(
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> query) {
        Caller.current().require(audience, SCOPE);
        List<String> named = query.getOrDefault(SUBJECT, List.of());
        if (named.size() != 1 || named.getFirst() == null || named.getFirst().isBlank()) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        return identities.entra(RealmContext.current().name(), named.getFirst());
    }
}
