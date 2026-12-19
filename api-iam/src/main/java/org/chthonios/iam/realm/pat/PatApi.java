package org.chthonios.iam.realm.pat;

import org.chthonios.iam.realm.web.Refusal;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.chthonios.iam.realm.web.StrictJson;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Lets users manage their own personal access tokens. It needs a token for IAM with the scope {@code iam:tokens} that
 * the user got for themselves.
 *
 * @since 1.0.0
 */
@Tag(name = "IAM realms")
@ApiResponse(responseCode = "401", description = "The token is missing, invalid, expired or from another realm", content = @Content(schema = @Schema(implementation = Refusal.class)))
@ApiResponse(responseCode = "403", description = "The token is not for IAM or lacks the scope, or this kind of caller may not do this", content = @Content(schema = @Schema(implementation = Refusal.class)))
@RestController
@RequestMapping(IAM_API_PATH)
public class PatApi {

    /** The path of the endpoints within a realm. */
    public static final String PATH = "/tokens";

    private static final String REALM_PATH = "/realms/{realm}" + PATH;

    private final PatService pats;
    private final String audience;

    /**
     * @param pats     the keeper of personal access tokens
     * @param audience IAM's own audience
     */
    public PatApi(PatService pats, @Value(AUDIENCE_IAM) String audience) {
        this.pats = pats;
        this.audience = audience;
    }

    /**
     * @return the caller's tokens that are not revoked, without the tokens themselves
     */
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(operationId = "listOwnTokens", summary = "The caller's personal access tokens", parameters =
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"))
    @GetMapping(value = REALM_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Pat> list() {
        return pats.list(owner());
    }

    /**
     * Issues a token. This is the only time the token itself is returned.
     *
     * @param body a {@link PatRequest} as JSON
     * @return the new token with its effective expiry, including any provider evidence deadline
     */
    @ApiResponse(responseCode = "400", description = "The request is malformed, or a value is missing or not allowed", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @Operation(operationId = "issueToken", summary = "Issue a personal access token. The token is shown only here", parameters =
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = PatRequest.class))))
    @PostMapping(value = REALM_PATH, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Pat issue(@RequestBody(required = false) byte[] body) {
        return pats.issue(owner(), StrictJson.read(body, PatRequest.class));
    }

    /**
     * Revokes one of the caller's tokens.
     *
     * @param id the token's ID
     */
    @ApiResponse(responseCode = "404", description = "The caller has no such token", content = @Content(schema = @Schema(implementation = Refusal.class)))
    @Operation(operationId = "revokeOwnToken", summary = "Revoke a personal access token", parameters =
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"))
    @DeleteMapping(REALM_PATH + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@Parameter(description = "The token's ID, not the token") @PathVariable("id") String id) {
        if (!pats.revoke(owner(), id)) {
            throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
        }
    }

    private Caller owner() {
        Caller caller = Caller.current();
        PatService.requireOwner(caller, audience);
        return caller;
    }
}
