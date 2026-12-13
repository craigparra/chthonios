package org.chthonios.iam.realm.pat;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.chthonios.iam.realm.oauth.Caller;
import org.chthonios.iam.realm.oauth.OAuthErrors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;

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
@RestController
@RequestMapping(IAM_API_PATH)
public class PatApi {

    /** The path of the endpoints within a realm. */
    public static final String PATH = "/tokens";

    private static final String REALM_PATH = "/realms/{realm}" + PATH;
    private static final String SCOPE = "iam:tokens";

    // A field that is left out means no limit, so a misspelt one must be refused rather than ignored.
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfigDefaults(config -> {
                for (CoercionInputShape shape : CoercionInputShape.values()) {
                    config.setCoercion(shape, CoercionAction.Fail);
                }
            }).build();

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
    @Operation(summary = "The caller's personal access tokens", parameters =
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"))
    @GetMapping(value = REALM_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Pat> list() {
        return pats.list(owner());
    }

    /**
     * Issues a token. This is the only time the token itself is returned.
     *
     * @param body a {@link PatRequest} as JSON
     * @return the new token
     */
    @Operation(summary = "Issue a personal access token", parameters =
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = PatRequest.class))))
    @PostMapping(value = REALM_PATH, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Pat issue(@RequestBody(required = false) byte[] body) {
        return pats.issue(owner(), read(body));
    }

    /**
     * Revokes one of the caller's tokens.
     *
     * @param id the token's ID
     */
    @Operation(summary = "Revoke a personal access token", parameters =
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name"))
    @DeleteMapping(REALM_PATH + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable("id") String id) {
        if (!pats.revoke(owner(), id)) {
            throw OAuthErrors.refused(OAuthErrors.NOT_FOUND);
        }
    }

    private Caller owner() {
        Caller caller = Caller.current();
        caller.requireNoActor();
        if (caller.client()) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.ACCESS_DENIED);
        }
        caller.require(audience, SCOPE);
        return caller;
    }

    private static PatRequest read(byte[] body) {
        PatRequest request;
        try {
            request = body == null ? null : STRICT.readValue(body, PatRequest.class);
        } catch (JacksonException e) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        if (request == null) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
        }
        return request;
    }
}
