package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.RealmProperties.Graph;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Uses Graph application permissions and the user's tenant object ID, never an upstream bearer token. */
final class GraphGroups implements ExternalGroups {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @Override
    public Set<String> load(LinkedUser user) {
        try {
            Graph graph = user.settings.graph();
            String form = "grant_type=client_credentials&client_id=" + URLEncoder.encode(graph.clientId(), UTF_8)
                    + "&client_secret=" + URLEncoder.encode(graph.clientSecret(), UTF_8)
                    + "&scope=" + URLEncoder.encode(graph.scope(), UTF_8);
            var token = request(HttpRequest.newBuilder(graph.tokenUri())
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))).path("access_token");
            if (!token.isString() || token.asString().isBlank()) {
                throw unavailable();
            }
            String authorization = "Bearer " + token.asString();
            String account = graph.baseUri().toString().replaceFirst("/$", "") + "/users/" + user.binding.oid();
            var enabled = get(URI.create(account + "?$select=accountEnabled"), authorization).path("accountEnabled");
            if (!enabled.isBoolean()) {
                throw unavailable();
            }
            if (!enabled.asBoolean()) {
                throw new ProviderAdmission.Denied();
            }
            return pages(account + "/transitiveMemberOf/microsoft.graph.group", authorization);
        } catch (ProviderAdmission.Denied denied) {
            throw denied;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException | RuntimeException failure) {
            // Upstream exceptions can contain request URIs, credentials or response content.
            throw unavailable();
        }
    }

    private Set<String> pages(String endpoint, String authorization) throws IOException, InterruptedException {
        var seen = new HashSet<URI>();
        var ids = new HashSet<String>();
        URI page = URI.create(endpoint + "?$select=id&$count=true");
        long expected = -1;
        while (seen.size() < 100 && seen.add(page)) {
            JsonNode result = get(page, authorization);
            if (!result.path("value").isArray()) {
                throw unavailable();
            }
            if (expected < 0 || result.has("@odata.count")) {
                var count = result.path("@odata.count");
                if (!count.isIntegralNumber() || !count.canConvertToInt() || count.asLong() < 0
                        || expected >= 0 && count.asLong() != expected) {
                    throw unavailable();
                }
                expected = count.asLong();
            }
            for (var item : result.get("value")) {
                var id = item.path("id");
                if (!id.isString() || !ExternalGroups.valid(id.asString()) || !ids.add(id.asString())) {
                    throw unavailable();
                }
            }
            if (!result.has("@odata.nextLink")) {
                if (expected != ids.size()) {
                    throw unavailable();
                }
                return Set.copyOf(ids);
            }
            JsonNode next = result.get("@odata.nextLink");
            if (!next.isString() || !next.asString().startsWith(endpoint + "?")) {
                throw unavailable();
            }
            page = URI.create(next.asString());
            if (page.getRawFragment() != null || page.getRawQuery().isBlank()) {
                throw unavailable();
            }
        }
        throw unavailable();
    }

    private JsonNode get(URI uri, String authorization) throws IOException, InterruptedException {
        return request(HttpRequest.newBuilder(uri).header("Authorization", authorization)
                .header("ConsistencyLevel", "eventual"));
    }

    private JsonNode request(HttpRequest.Builder request) throws IOException, InterruptedException {
        var reply = CLIENT.send(request.timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofByteArray());
        if (reply.statusCode() != 200) {
            throw unavailable();
        }
        JsonNode body = JSON.readTree(reply.body());
        if (!body.isObject() || body.has("error")) {
            throw unavailable();
        }
        return body;
    }

    private static SourceUnavailableException unavailable() {
        return new SourceUnavailableException("Graph membership unavailable");
    }
}
