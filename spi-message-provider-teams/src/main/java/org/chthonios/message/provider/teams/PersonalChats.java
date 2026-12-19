package org.chthonios.message.provider.teams;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * A person's personal chat with the bot, through Microsoft Graph: find the app's installation for the user, install it
 * when absent, and read the installation's chat, whose ID is the Bot Framework conversation ID. Conversation IDs are
 * cached; concurrent lookups for one person share a single Graph exchange. A failed lookup logs one fixed WARN with the
 * step and the HTTP status only, from the delivery that ran it: oids, installation and chat IDs are personal
 * identifiers, and bodies, tokens and exception text can carry them.
 */
final class PersonalChats {
    private static final Logger LOG = LoggerFactory.getLogger(PersonalChats.class);
    // Graph installation IDs are standard base64.
    private static final Pattern INSTALLATION_ID = Pattern.compile("[A-Za-z0-9+/=_-]{1,1024}");

    private final HttpAdapter graph;
    private final String appCatalogId;
    private final ChatCache cache;
    private final Duration wait;
    private final ConcurrentHashMap<String, CompletableFuture<String>> lookups = new ConcurrentHashMap<>();

    PersonalChats(HttpAdapter graph, String appCatalogId, ChatCache cache, Duration wait) {
        this.graph = graph;
        this.appCatalogId = appCatalogId;
        this.cache = cache;
        this.wait = wait;
    }

    /** The conversation ID of the person's chat with the bot, or null when Graph could not supply one. */
    String conversation(String oid, String correlationId) {
        var key = oid.toLowerCase(Locale.ROOT);
        var cached = cache.get(key);
        if (cached != null) return cached;
        var mine = new CompletableFuture<String>();
        var running = lookups.putIfAbsent(key, mine);
        if (running != null) return await(running);
        try {
            // Another lookup may have finished between the cache miss and claiming this one.
            var found = cache.get(key);
            if (found == null) {
                found = lookup(key, correlationId);
                if (found != null) cache.put(key, found);
            }
            mine.complete(found);
            return found;
        } finally {
            // Whatever ended the lookup, even an Error, release the waiters; a no-op after the complete above.
            mine.complete(null);
            lookups.remove(key, mine);
        }
    }

    /** Forget a conversation the connector no longer knows, and look it up again. */
    String refresh(String oid, String stale, String correlationId) {
        forget(oid, stale);
        return conversation(oid, correlationId);
    }

    /** Forget a conversation the connector no longer knows. */
    void forget(String oid, String stale) {
        cache.evict(oid.toLowerCase(Locale.ROOT), stale);
    }

    /** Another delivery's lookup result, or null (no chat) when it failed or took longer than the bound. */
    private String await(CompletableFuture<String> running) {
        try {
            return running.get(wait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException | TimeoutException failed) {
            return null;
        }
    }

    private String lookup(String oid, String correlationId) {
        var apps = "/users/" + oid + "/teamwork/installedApps";
        var listed = installation(apps, correlationId);
        if (listed == null) return null;
        var installation = listed.id();
        if (installation == null) {
            var bind = JsonNodeFactory.instance.objectNode().put("teamsApp@odata.bind",
                    "https://graph.microsoft.com/v1.0/appCatalogs/teamsApps/" + appCatalogId);
            var installed = call(new HttpRequestContext(Map.of("Content-Type", "application/json"), null, "POST",
                    apps, null).withJson(bind), correlationId);
            // 409: someone else installed it first, which is what we wanted.
            if (installed == null || !(success(installed) || Integer.valueOf(409).equals(installed.status()))) {
                return failed("install", installed);
            }
            // The install replies with no body; the listing now carries the installation ID.
            listed = installation(apps, correlationId);
            installation = listed == null ? null : listed.id();
            if (installation == null) {
                // A null listing already logged; an empty one is Graph not listing the new installation yet.
                return listed == null ? null : failed("list", 200);
            }
        }
        var chat = call(new HttpRequestContext(Map.of(), null, "GET",
                apps + "/" + installation.replace("+", "%2B").replace("/", "%2F") + "/chat", null), correlationId);
        var id = chat == null || !success(chat) ? null : text(chat.body(), "id");
        if (id != null && TeamsTarget.CHANNEL_ID.matcher(id).matches()) return id;
        return failed("chat", chat);
    }

    /** One WARN for a failed lookup: the step and the HTTP status, or a fixed phrase when there is none. */
    private static String failed(String step, HttpResponseContext reply) {
        return failed(step, reply == null ? null : reply.status());
    }

    private static String failed(String step, Integer status) {
        if (status == null) {
            LOG.warn("Teams chat lookup failed at step {} (no HTTP status)", step);
        } else {
            LOG.warn("Teams chat lookup failed at step {} (HTTP status {})", step, status.intValue());
        }
        return null;
    }

    /** A listing Graph answered: the installation ID, or a null ID when the app isn't installed. */
    private record Listing(String id) {}

    private static final Listing NOT_INSTALLED = new Listing(null);

    /** The app's installation for the user, or null (after logging) when Graph didn't answer the listing usably. */
    private Listing installation(String apps, String correlationId) {
        var listed = call(new HttpRequestContext(Map.of(), Map.of("$expand", "teamsApp",
                "$filter", "teamsApp/id eq '" + appCatalogId + "'"), "GET", apps, null), correlationId);
        // An error doesn't mean the app is absent, so only an answered, empty listing leads to an install.
        if (listed == null || !success(listed) || listed.body() == null) {
            failed("list", listed);
            return null;
        }
        var value = listed.body().path("value");
        if (!value.isArray()) {
            failed("list", listed);
            return null;
        }
        if (value.isEmpty()) return NOT_INSTALLED;
        var id = text(value.get(0), "id");
        if (id != null && INSTALLATION_ID.matcher(id).matches()) return new Listing(id);
        failed("list", listed);
        return null;
    }

    private HttpResponseContext call(HttpRequestContext request, String correlationId) {
        try {
            return graph.request(request, correlationId).getBody();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception failed) {
            return null;
        }
    }

    private static boolean success(HttpResponseContext reply) {
        var status = reply.status();
        return status != null && status >= 200 && status < 300 && reply.failure() == null;
    }

    private static String text(JsonNode node, String field) {
        var value = node == null ? null : node.path(field);
        return value != null && value.isString() ? value.stringValue() : null;
    }
}
