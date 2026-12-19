package org.chthonios.iam.realm.browser;

import org.chthonios.iam.realm.web.Refusal;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.chthonios.iam.realm.web.StrictJson;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static org.chthonios.core.conf.Properties.IAM_API_PATH;
import static org.springframework.security.oauth2.core.OAuth2ErrorCodes.INVALID_CLIENT;

/** Machine-only back channel. Interactive pages are never dispatched through these operations. */
@Tag(name = "IAM application sessions", description = "The back channel with which a registered application signs people in "
        + "through IAM. The application's machine client authenticates with its ID and secret.")
@SecurityRequirement(name = "basicAuth")
@ApiResponse(responseCode = "400", description = "The request is malformed, or a value is wrong, used or expired", content = @Content(schema = @Schema(implementation = Refusal.class)))
@ApiResponse(responseCode = "401", description = "The client is unknown or its secret is wrong", content = @Content(schema = @Schema(implementation = Refusal.class)))
@RestController
@RequestMapping(value = IAM_API_PATH + "/realms/{realm}/browser", consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
class ApplicationApi {

    private final ApplicationSessions sessions;

    ApplicationApi(ApplicationSessions sessions) {
        this.sessions = sessions;
    }

    /** Starts a sign-in for an application and returns where to send the browser. */
    @Operation(summary = "Start a sign-in for an application", requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true, content = @Content(schema = @Schema(implementation = Start.class))))
    @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(schema = @Schema(type = "object",
            example = "{\"authorization_url\":\"https://iam.example.org/iam/realms/default/oauth2/authorize?...\",\"issuer\":\"https://iam.example.org/iam/realms/default\",\"state\":\"opaque\"}")))
    @PostMapping("/start")
    Map<String, String> start(OAuth2ClientAuthenticationToken client, @RequestBody byte[] body) {
        var request = StrictJson.read(body, Start.class);
        return sessions.start(machine(client), request.app(), request.path(), request.binding());
    }

    /** Completes an application's sign-in and returns its session. */
    @Operation(summary = "Complete an application's sign-in", requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true, content = @Content(schema = @Schema(implementation = Complete.class))))
    @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(schema = @Schema(type = "object",
            example = "{\"handle\":\"opaque\",\"path\":\"/cli/\",\"issuer\":\"https://iam.example.org/iam/realms/default\",\"expires_at\":0}")))
    @PostMapping("/complete")
    Map<String, Object> complete(OAuth2ClientAuthenticationToken client, @RequestBody byte[] body) {
        var request = StrictJson.read(body, Complete.class);
        return sessions.complete(machine(client), request.state(), request.code(), request.binding());
    }

    /** Returns an access token for an application's session. */
    @Operation(operationId = "resolveSession", summary = "Get an access token for an application's session", requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true, content = @Content(schema = @Schema(implementation = Resolve.class))))
    @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(schema = @Schema(type = "object",
            example = "{\"access_token\":\"eyJ...\"}")))
    @PostMapping("/resolve")
    Map<String, String> resolve(OAuth2ClientAuthenticationToken client, @RequestBody byte[] body) {
        return Map.of("access_token", sessions.resolve(machine(client), StrictJson.read(body, Resolve.class).handle()));
    }

    private static String machine(OAuth2ClientAuthenticationToken client) {
        if (client == null || !client.isAuthenticated() || client.getRegisteredClient() == null) {
            throw OAuthErrors.refused(INVALID_CLIENT);
        }
        return client.getRegisteredClient().getClientId();
    }

    private record Start(String app, String path, String binding) {
        @Override public String toString() { return "Start[]"; }
    }

    private record Complete(String state, String code, String binding) {
        @Override public String toString() { return "Complete[]"; }
    }

    private record Resolve(String handle) {
        @Override public String toString() { return "Resolve[]"; }
    }
}
