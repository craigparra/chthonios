package org.chthonios.http.bus;

import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.io.Closer;
import org.apache.hc.core5.util.Timeout;
import org.chthonios.core.model.HttpEncoding;
import org.chthonios.core.model.HttpEntities;
import org.chthonios.core.model.HttpFailure;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.http.auth.AuthorizationLease;
import org.chthonios.http.conf.AdapterDefinition;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** One pool per immutable adapter. The route owns admission and this client's lifetime. */
final class BackendHttp implements AutoCloseable {
    private static final HttpFailure INVALID = new HttpFailure("INVALID_REQUEST", "Invalid HTTP request");
    private static final HttpFailure AUTHENTICATION = new HttpFailure("AUTHENTICATION", "Backend authentication failed");
    private static final HttpFailure CONNECT = new HttpFailure("CONNECT", "Backend connection failed");
    private static final HttpFailure TIMEOUT = new HttpFailure("TIMEOUT", "Backend request timed out");
    private static final HttpFailure SIZE = new HttpFailure("SIZE", "HTTP entity exceeds size limit");
    private static final HttpFailure IO = new HttpFailure("BACKEND_IO", "Backend exchange failed");

    private final Map<AdapterDefinition, CloseableHttpClient> clients = new HashMap<>();
    private boolean closed;

    private synchronized CloseableHttpClient client(AdapterDefinition adapter) {
        if (closed) return null;
        return clients.computeIfAbsent(adapter, key -> {
            var limits = key.limits();
            var connection = ConnectionConfig.custom()
                    .setConnectTimeout(Timeout.of(limits.connectTimeout())).build();
            var pool = PoolingHttpClientConnectionManagerBuilder.create()
                    .setDefaultConnectionConfig(connection)
                    .setMaxConnTotal(limits.maxConcurrency())
                    .setMaxConnPerRoute(limits.maxConcurrency()).build();
            var config = RequestConfig.custom()
                    .setConnectionRequestTimeout(Timeout.of(limits.capacityTimeout()))
                    .setResponseTimeout(Timeout.of(limits.responseTimeout()))
                    .setAuthenticationEnabled(false).setProtocolUpgradeEnabled(false).build();
            return HttpClients.custom().setConnectionManager(pool).setDefaultRequestConfig(config)
                    .disableAutomaticRetries().disableRedirectHandling().disableCookieManagement()
                    .disableAuthCaching().disableConnectionState().disableContentCompression().build();
        });
    }

    @Override public synchronized void close() {
        closed = true;
        clients.values().forEach(client -> client.close(CloseMode.IMMEDIATE));
        clients.clear();
    }

    /** Sends one request to a backend and returns its reply or a failure. */
    HttpResponseContext execute(AdapterDefinition adapter, HttpRequestContext context) {
        if (context == null) return Metadata.NONE.failure(INVALID);
        HttpUriRequestBase request;
        try {
            var prepared = BackendRequest.prepare(adapter, context);
            request = new HttpUriRequestBase(prepared.method(), prepared.uri());
            prepared.headers().forEach(request::setHeader);
            if (prepared.entity() != null) request.setEntity(new ByteArrayEntity(prepared.entity(), null));
        } catch (InvalidItem invalid) {
            var failure = invalid.failure();
            return Metadata.NONE.failure("VALIDATION".equals(failure.code()) ? INVALID : failure);
        } catch (IllegalArgumentException invalid) {
            return Metadata.NONE.failure(INVALID);
        }

        long deadline = System.nanoTime() + adapter.limits().responseTimeout().toNanos();
        var client = client(adapter);
        if (client == null || Thread.currentThread().isInterrupted()) return Metadata.NONE.failure(IO);
        // Socket timeouts reset on each read. Bound the whole operation, including slow streams.
        var call = new Call(adapter, request);
        var task = new FutureTask<>(() -> call.exchange(client, context.responseEncoding(), deadline));
        Thread.startVirtualThread(task);
        try {
            return task.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException timeout) {
            return call.metadata.failure(TIMEOUT);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return call.metadata.failure(IO);
        } catch (ExecutionException failed) {
            return call.metadata.failure(switch (failed.getCause()) {
                case SocketTimeoutException _, ConnectionRequestTimeoutException _ -> TIMEOUT;
                case ConnectException _, UnknownHostException _, NoRouteToHostException _ -> CONNECT;
                default -> IO;
            });
        } finally {
            if (!task.isDone()) {
                request.cancel();
                task.cancel(true);
            }
        }
    }

    private static final class Call {
        private final AdapterDefinition adapter;
        private final HttpUriRequestBase request;
        private volatile Metadata metadata = Metadata.NONE;

        private Call(AdapterDefinition adapter, HttpUriRequestBase request) {
            this.adapter = adapter;
            this.request = request;
        }

        /** Authenticates and sends the request before the deadline. */
        HttpResponseContext exchange(CloseableHttpClient client, HttpEncoding encoding, long deadline)
                throws IOException, InterruptedException {
            if (deadline - System.nanoTime() <= 0) return metadata.failure(TIMEOUT);
            AuthorizationLease lease;
            try {
                lease = adapter.authentication().acquire(deadline);
                if (lease.authorization() != null) request.setHeader("Authorization", lease.authorization());
            } catch (SocketTimeoutException timeout) {
                return metadata.failure(TIMEOUT);
            } catch (IOException | RuntimeException failed) {
                return metadata.failure(AUTHENTICATION);
            }

            // A strategy may finish after the caller has stopped waiting, even after interruption.
            if (deadline - System.nanoTime() <= 0) return metadata.failure(TIMEOUT);
            if (request.isCancelled() || Thread.currentThread().isInterrupted()) return metadata.failure(IO);
            int limit = adapter.limits().maxBodyBytes();
            var response = client.executeOpen(null, request, null);
            try {
                metadata = Metadata.from(adapter, response);
                if (metadata.status() == 401) adapter.authentication().rejected(lease);
                var entity = response.getEntity();
                byte[] bytes = null;
                if (entity != null && !"HEAD".equalsIgnoreCase(request.getMethod())
                        && !List.of(204, 205, 304).contains(metadata.status())) {
                    if (entity.getContentLength() <= limit) bytes = entity.getContent().readNBytes(limit + 1);
                    if (bytes == null || bytes.length > limit) {
                        // Apache would otherwise drain the remainder of an unbounded stream on close.
                        request.cancel();
                        return metadata.failure(SIZE);
                    }
                }
                return HttpEntities.decode(metadata.status(), metadata.headers(), bytes, encoding, limit);
            } finally {
                // Closing an aborted socket must not replace the original outcome.
                Closer.closeQuietly(response);
            }
        }
    }

    private record Metadata(Integer status, Map<String, List<String>> headers) {
        private static final Metadata NONE = new Metadata(null, Map.of());

        /** Reads the status and permitted headers of a backend's reply. */
        static Metadata from(AdapterDefinition adapter, ClassicHttpResponse response) {
            var fields = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
            for (var header : response.getHeaders())
                fields.computeIfAbsent(header.getName(), key -> new ArrayList<>()).add(header.getValue());
            var allowed = new HashMap<>(BackendHeaders.response(adapter, fields));
            // The header policy separates Content-Type from ordinary response headers.
            boolean localType = fields.getOrDefault("Connection", List.of()).stream()
                    .flatMap(value -> Arrays.stream(value.split(",")))
                    .anyMatch(field -> field.trim().equalsIgnoreCase("Content-Type"));
            if (!localType && fields.containsKey("Content-Type"))
                allowed.put("Content-Type", fields.get("Content-Type"));
            return new Metadata(response.getCode(), allowed);
        }

        /** Returns a failure that keeps the status and headers received so far. */
        HttpResponseContext failure(HttpFailure failure) {
            var allowed = new HashMap<>(headers);
            var types = allowed.remove("Content-Type");
            return new HttpResponseContext(status, allowed, types == null ? null : String.join(", ", types),
                    null, null, failure);
        }

        @Override public String toString() { return "Metadata[status=" + status + "]"; }
    }
}
