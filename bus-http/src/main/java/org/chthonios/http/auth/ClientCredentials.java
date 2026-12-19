package org.chthonios.http.auth;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;

/** One grant and one acquisition at a time per configured adapter. */
final class ClientCredentials implements BackendAuthentication {
    private final TokenEndpoint endpoint;
    private final LongSupplier ticker;
    private AuthorizationLease current;
    private long renewAt;
    private CompletableFuture<AuthorizationLease> pending;

    ClientCredentials(TokenEndpoint endpoint, LongSupplier ticker) {
        this.endpoint = endpoint;
        this.ticker = ticker;
    }

    @Override public AuthorizationLease acquire(long deadlineNanos) throws IOException, InterruptedException {
        CompletableFuture<AuthorizationLease> flight;
        boolean owner;
        synchronized (this) {
            remaining(deadlineNanos);
            if (current != null && renewAt - ticker.getAsLong() > 0) return current;
            current = null;
            owner = pending == null;
            if (owner) pending = new CompletableFuture<>();
            flight = pending;
        }
        if (owner) return issue(flight, deadlineNanos);
        try {
            var lease = flight.get(remaining(deadlineNanos), NANOSECONDS);
            synchronized (this) {
                remaining(deadlineNanos);
                if (current != lease || renewAt - ticker.getAsLong() <= 0) throw new IOException("Grant unavailable");
                return lease;
            }
        } catch (TimeoutException ignored) {
            throw new SocketTimeoutException();
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof SocketTimeoutException) throw new SocketTimeoutException();
            throw new IOException("Grant unavailable");
        }
    }

    private AuthorizationLease issue(CompletableFuture<AuthorizationLease> flight, long deadlineNanos)
            throws IOException, InterruptedException {
        try {
            long start = ticker.getAsLong();
            TokenEndpoint.IssuedToken token;
            try {
                token = endpoint.fetch(deadlineNanos);
            } catch (InterruptedException cancelled) {
                // The outer HTTP deadline may interrupt us before the token timer fires.
                // Share that timeout with later callers, preserving earlier cancellation.
                remaining(deadlineNanos);
                throw cancelled;
            }
            long lifetime = SECONDS.toNanos(token.seconds());
            long renewal = start + lifetime - Math.min(lifetime / 10, SECONDS.toNanos(60));
            var lease = new AuthorizationLease("Bearer " + token.value());
            synchronized (this) {
                remaining(deadlineNanos);
                if (renewal - ticker.getAsLong() <= 0) throw new IOException("Grant expired");
                renewAt = renewal;
                current = lease;
                flight.complete(lease);
                pending = null;
                return lease;
            }
        } catch (IOException | InterruptedException | RuntimeException | Error failed) {
            synchronized (this) {
                flight.completeExceptionally(failed);
                pending = null;
            }
            throw failed;
        }
    }

    @Override public synchronized void rejected(AuthorizationLease used) {
        if (current == used) current = null;
    }

    /** Returns the nanoseconds left before a deadline. Throws when none are left. */
    static long remaining(long deadlineNanos) throws SocketTimeoutException {
        long left = deadlineNanos - System.nanoTime();
        if (left <= 0) throw new SocketTimeoutException();
        return left;
    }
}
