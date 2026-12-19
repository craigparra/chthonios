package org.chthonios.http.auth;

import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.io.Closer;
import org.apache.hc.core5.util.Timeout;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.util.Base64;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static org.chthonios.http.auth.ClientCredentials.remaining;

/** Dedicated token POST, independent of backend headers, cookies and request routing. */
final class TokenEndpoint {
    private static final int LIMIT = 64 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final URI uri;
    private final SSLContext tls;
    private final String form;
    private final String authorization;

    /** An access token and its lifetime. */
    record IssuedToken(String value, long seconds) {
        @Override public String toString() { return "IssuedToken[redacted]"; }
    }

    TokenEndpoint(URI uri, SSLContext tls, String id, String secret, String scope, boolean basic) {
        this.uri = uri;
        this.tls = tls;
        String grant = "grant_type=client_credentials";
        if (scope != null && !scope.isBlank()) grant += "&scope=" + URLEncoder.encode(scope, UTF_8);
        String client = URLEncoder.encode(id, UTF_8);
        String password = URLEncoder.encode(secret, UTF_8);
        if (basic) {
            authorization = "Basic " + Base64.getEncoder().encodeToString((client + ":" + password).getBytes(UTF_8));
            form = grant;
        } else {
            authorization = null;
            form = grant + "&client_id=" + client + "&client_secret=" + password;
        }
    }

    /** Requests an access token, giving up at the deadline. */
    IssuedToken fetch(long deadlineNanos) throws IOException, InterruptedException {
        remaining(deadlineNanos);
        var request = new HttpPost(uri);
        request.setEntity(new StringEntity(form, ContentType.APPLICATION_FORM_URLENCODED.withCharset(UTF_8)));
        if (authorization != null) request.setHeader("Authorization", authorization);
        // A per-read timeout cannot bound a response that keeps trickling bytes.
        var task = new FutureTask<>(() -> exchange(request, deadlineNanos));
        Thread.startVirtualThread(task);
        try {
            return task.get(remaining(deadlineNanos), NANOSECONDS);
        } catch (TimeoutException ignored) {
            throw new SocketTimeoutException();
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof SocketTimeoutException) throw new SocketTimeoutException();
            // Neither parser nor transport diagnostics may escape with credentials.
            throw new IOException("Token acquisition failed");
        } finally {
            if (!task.isDone()) {
                request.cancel();
                task.cancel(true);
            }
        }
    }

    private IssuedToken exchange(HttpPost request, long deadlineNanos) throws IOException {
        var timeout = Timeout.ofMilliseconds(Math.max(1, NANOSECONDS.toMillis(remaining(deadlineNanos))));
        var pool = PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(timeout).build());
        if (tls != null) pool.setTlsSocketStrategy(ClientTlsStrategyBuilder.create().setSslContext(tls).buildClassic());
        var config = RequestConfig.custom().setConnectionRequestTimeout(timeout).setResponseTimeout(timeout)
                .setAuthenticationEnabled(false).setProtocolUpgradeEnabled(false).build();
        try (var client = HttpClients.custom().setConnectionManager(pool.build()).setDefaultRequestConfig(config)
                .disableAutomaticRetries().disableRedirectHandling().disableCookieManagement()
                .disableAuthCaching().disableConnectionState().disableContentCompression().build()) {
            remaining(deadlineNanos);
            var response = client.executeOpen(null, request, null);
            try {
                var entity = response.getEntity();
                if (response.getCode() != 200 || entity == null || entity.getContentLength() > LIMIT) throw invalid();
                var bytes = entity.getContent().readNBytes(LIMIT + 1);
                if (bytes.length > LIMIT) throw invalid();
                return parse(bytes);
            } finally {
                // Do not drain an unbounded response when closing.
                request.cancel();
                Closer.closeQuietly(response);
            }
        }
    }

    private static IssuedToken parse(byte[] bytes) throws IOException {
        var body = JSON.readTree(bytes);
        var type = body.path("token_type");
        var token = body.path("access_token");
        var expiry = body.path("expires_in");
        if (!type.isString() || !"Bearer".equalsIgnoreCase(type.stringValue())
                || !token.isString() || !token.stringValue().matches("[a-zA-Z0-9._~+/-]++=*")) throw invalid();
        long seconds;
        if (expiry.isIntegralNumber() && expiry.canConvertToLong()) seconds = expiry.longValue();
        else if (expiry.isString() && expiry.stringValue().matches("[0-9]+")) seconds = Long.parseLong(expiry.stringValue());
        else throw invalid();
        if (seconds <= 0 || seconds > NANOSECONDS.toSeconds(Long.MAX_VALUE)) throw invalid();
        return new IssuedToken(token.stringValue(), seconds);
    }

    private static IOException invalid() { return new IOException("Invalid token response"); }
}
