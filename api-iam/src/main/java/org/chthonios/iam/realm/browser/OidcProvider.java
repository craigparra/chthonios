package org.chthonios.iam.realm.browser;

import org.chthonios.iam.realm.PublicOrigin;
import org.chthonios.iam.realm.RealmProperties.Provider;
import org.chthonios.iam.realm.user.ExternalIdentities;
import org.chthonios.iam.realm.user.ProviderAdmission.Denied;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Back-channel requests never forward a code or secret across redirects, or copy upstream errors to a page. */
@Component
final class OidcProvider {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final Clock clock;

    OidcProvider(@Qualifier("iamBrowserClock") Clock clock) {
        this.clock = clock;
    }

    /**
     * @param provider a registration
     * @return the scopes to ask it for: Entra issues {@code oid} only with {@code profile}, and others need only
     *         {@code openid}
     */
    static String scope(Provider provider) {
        return ExternalIdentities.tenant(provider) == null ? "openid" : "openid profile";
    }

    /** Reads a provider's metadata. Refuses it when the issuer differs from the one configured. */
    JsonNode discover(Provider provider) {
        String issuer = provider.issuerUri().toString();
        var metadata = call(HttpRequest.newBuilder(URI.create(issuer.replaceFirst("/$", "")
                + "/.well-known/openid-configuration")));
        if (!issuer.equals(metadata.path("issuer").asString(""))) {
            throw new Denied();
        }
        return metadata;
    }

    /** Returns an endpoint from a provider's metadata. Refuses one that is unsafe or less secure than the issuer. */
    URI endpoint(Provider provider, JsonNode metadata, String name) {
        URI uri;
        try {
            uri = URI.create(metadata.path(name).asString(""));
        } catch (IllegalArgumentException malformed) {
            // The exception message includes untrusted provider data.
            throw new Denied();
        }
        if (!PublicOrigin.allows(uri) || uri.getPort() == 0 || uri.getPort() > 65535
                || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getRawQuery() != null || !"https".equalsIgnoreCase(uri.getScheme())
                && !("http".equalsIgnoreCase(provider.issuerUri().getScheme())
                && provider.issuerUri().getAuthority().equals(uri.getAuthority()))) {
            throw new Denied();
        }
        return uri;
    }

    /** Exchanges a code for the user's verified ID token. */
    OidcUser exchange(Provider provider, AttemptStore.Attempt attempt, String code) {
        var metadata = discover(provider);
        var endpoint = endpoint(provider, metadata, "token_endpoint");
        String body = "grant_type=authorization_code&client_id=" + encode(provider.clientId())
                + "&redirect_uri=" + encode(attempt.callback()) + "&code=" + encode(code)
                + "&code_verifier=" + attempt.verifier();
        var request = HttpRequest.newBuilder(endpoint).header("Content-Type", "application/x-www-form-urlencoded");
        if (provider.clientSecret() != null && !provider.clientSecret().isBlank()) {
            var methods = metadata.path("token_endpoint_auth_methods_supported");
            if (methods.isArray() && methods.valueStream().anyMatch(m -> "client_secret_post".equals(m.asString()))) {
                body += "&client_secret=" + encode(provider.clientSecret());
            } else {
                String credentials = encode(provider.clientId()) + ":" + encode(provider.clientSecret());
                request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(UTF_8)));
            }
        }
        var response = call(request.POST(HttpRequest.BodyPublishers.ofString(body)));
        if (response.has("error") || !response.path("id_token").isString()) {
            throw new Denied();
        }
        var registration = ClientRegistration.withRegistrationId(attempt.client()).clientId(provider.clientId())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).issuerUri(attempt.issuer())
                .authorizationUri(endpoint(provider, metadata, "authorization_endpoint").toString())
                .tokenUri(endpoint.toString()).redirectUri(attempt.callback()).scope(scope(provider).split(" ")).build();
        var validator = new OidcIdTokenValidator(registration);
        validator.setClock(clock);
        validator.setClockSkew(Duration.ZERO);
        var keys = endpoint(provider, metadata, "jwks_uri");
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(TIMEOUT);
        var decoder = NimbusJwtDecoder.withJwkSetUri(keys.toString())
                .restOperations(new RestTemplate(factory)).build();
        decoder.setJwtValidator(validator);
        try {
            var token = decoder.decode(response.path("id_token").asString());
            if (!attempt.nonce().equals(token.getClaims().get("nonce"))
                    || !attempt.issuer().equals(token.getClaimAsString("iss"))
                    || token.getNotBefore() != null && token.getNotBefore().isAfter(clock.instant())
                    || !clock.instant().isBefore(token.getExpiresAt())) {
                throw new Denied();
            }
            return new DefaultOidcUser(List.of(), new OidcIdToken(token.getTokenValue(), token.getIssuedAt(),
                    token.getExpiresAt(), token.getClaims()));
        } catch (JwtException | IllegalArgumentException invalid) {
            throw new Denied();
        }
    }

    private JsonNode call(HttpRequest.Builder request) {
        try {
            var response = http.send(request.timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 400 || response.statusCode() == 401) {
                throw new Denied();
            }
            if (response.statusCode() == 200) {
                return JSON.readTree(response.body());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | tools.jackson.core.JacksonException ignored) {
            // Do not attach request details or untrusted response bodies to exceptions.
        }
        throw new SourceUnavailableException("Identity provider unavailable");
    }

    /** Encodes a value for a URL. */
    static String encode(String value) {
        return URLEncoder.encode(value, UTF_8);
    }
}
