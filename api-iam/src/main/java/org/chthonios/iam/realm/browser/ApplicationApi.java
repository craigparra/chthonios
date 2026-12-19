package org.chthonios.iam.realm.browser;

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
@RestController
@RequestMapping(value = IAM_API_PATH + "/realms/{realm}/browser", consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.APPLICATION_JSON_VALUE)
class ApplicationApi {

    private final ApplicationSessions sessions;

    ApplicationApi(ApplicationSessions sessions) {
        this.sessions = sessions;
    }

    /** Starts a sign-in for an application and returns where to send the browser. */
    @PostMapping("/start")
    Map<String, String> start(OAuth2ClientAuthenticationToken client, @RequestBody byte[] body) {
        var request = StrictJson.read(body, Start.class);
        return sessions.start(machine(client), request.app(), request.path(), request.binding());
    }

    /** Completes an application's sign-in and returns its session. */
    @PostMapping("/complete")
    Map<String, Object> complete(OAuth2ClientAuthenticationToken client, @RequestBody byte[] body) {
        var request = StrictJson.read(body, Complete.class);
        return sessions.complete(machine(client), request.state(), request.code(), request.binding());
    }

    /** Returns an access token for an application's session. */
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
