package org.chthonios.core.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.sdk.Iam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Signs the service in to each trusted realm for IAM's group lookup. Each realm has its own token, renewed
 * a minute before expiry.
 *
 * @since 1.0.0
 */
public class ServiceToken {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceToken.class);

    private final Iam iam;
    private final String basic;
    private final Map<String, String> grant;
    private final Map<String, Token> tokens = new HashMap<>();
    private final Ticker ticker;
    private final Cache<String, Boolean> warned;

    /**
     * @param iam          the bus client
     * @param realms       where the service may send its credentials
     * @param iamAudience  IAM's audience
     * @param clientId     the service's registered client ID
     * @param clientSecret the client's secret
     */
    public ServiceToken(Iam iam, TrustedRealms realms, String iamAudience, String clientId, String clientSecret) {
        this(iam, realms, iamAudience, clientId, clientSecret, Ticker.systemTicker());
    }

    ServiceToken(Iam iam, TrustedRealms realms, String iamAudience, String clientId, String clientSecret, Ticker ticker) {
        this.iam = iam;
        this.basic = Iam.basic(clientId, clientSecret);
        this.grant = Map.of("grant_type", "client_credentials", "resource", iamAudience, "scope", "iam:groups");
        this.ticker = ticker;
        for (String realm : realms.names()) {
            tokens.put(realm, new Token());
        }
        warned = Caffeine.newBuilder().ticker(ticker).expireAfterWrite(Duration.ofMinutes(1)).build();
    }

    /**
     * @param realm the user's realm
     * @return the service's access token without the Bearer prefix
     * @throws ServiceUnavailableException if the realm is not trusted or IAM cannot supply a token
     */
    public String get(String realm) throws ServiceUnavailableException {
        Token token = tokens.get(realm);
        if (token == null) {
            throw new ServiceUnavailableException();
        }
        synchronized (token) {
            long now = ticker.read();
            if (token.value != null && now - token.issued < token.keep) {
                return token.value;
            }
            token.value = null;
            Iam.Reply reply;
            try {
                reply = iam.call(realm, "token", basic, grant);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw unavailable(realm, "token", null);
            } catch (Exception e) {
                throw unavailable(realm, "token", null);
            }
            JsonNode body = reply.body();
            if (reply.status() != 200 || body == null
                    || !body.path("token_type").isString()
                    || !"Bearer".equalsIgnoreCase(body.get("token_type").stringValue())) {
                throw unavailable(realm, "token", reply.status());
            }
            JsonNode access = body.path("access_token");
            JsonNode expires = body.path("expires_in");
            if (!access.isString() || access.stringValue().isBlank() || !expires.isIntegralNumber()
                    || !expires.canConvertToLong() || expires.longValue() < 1) {
                throw unavailable(realm, "token", reply.status());
            }
            token.value = access.stringValue();
            token.issued = now;
            token.keep = TimeUnit.SECONDS.toNanos(expires.longValue() - 60);
            return token.value;
        }
    }

    // A late 401 for the old token must not discard a replacement already obtained by another caller.
    /** Discards a token that IAM refused, unless it has already been replaced. */
    void rejected(String realm, String value) {
        Token token = tokens.get(realm);
        synchronized (token) {
            if (value.equals(token.value)) {
                token.value = null;
            }
        }
    }

    /** Returns an unavailable error, logging a realm's failures only occasionally. */
    ServiceUnavailableException unavailable(String realm, String operation, Integer status) {
        if (warned.asMap().putIfAbsent(realm, true) == null) {
            LOG.warn("IAM {} failed in realm '{}' with status {}", operation, realm, status == null ? "unknown" : status);
        }
        return new ServiceUnavailableException();
    }

    private static class Token {
        String value;
        long issued;
        long keep;
    }
}
