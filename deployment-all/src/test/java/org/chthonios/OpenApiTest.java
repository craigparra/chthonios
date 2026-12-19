package org.chthonios;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks the OpenAPI description that the complete application generates. */
class OpenApiTest {
    private static final Pattern PATH_PARAMETER = Pattern.compile("\\{(\\w+)}");
    private static final Set<String> TYPES = Set.of("string", "integer", "number", "boolean", "object", "array", "null");
    /** Open reads that take nothing a caller can get wrong. */
    private static final Set<String> CANNOT_REFUSE = Set.of("get /versions", "get /attachments", "get /encryption/algorithms");
    /** Writes that the path alone describes. */
    private static final Set<String> NO_BODY = Set.of("/-/transform", "/{toName}", "/secret", "/keys/rotate", "/{action}",
            "/suspend", "/attribute");

    @TempDir Path home;

    @Test
    void describesThePublicApi() throws Exception {
        int port = TestSocketUtils.findAvailableTcpPort();
        try (var context = new SpringApplication(Application.class).run("--spring.profiles.active=in-memory",
                "--server.port=" + port, "--server.address=127.0.0.1", "--management.server.port=0",
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(), "--chthonios.home=" + home,
                "--chthonios.passphrase=openapi-fixture", "--logging.level.root=WARN");
             var client = HttpClient.newHttpClient()) {
            var reply = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs"))
                    .build(), BodyHandlers.ofString());
            Files.writeString(Path.of("target/openapi.json"), reply.body());
            assertEquals(200, reply.statusCode());
            var api = new JsonMapper().readTree(reply.body());
            assertEquals(List.of(), problems(api), "target/openapi.json holds the description");
        }
    }

    /** What a reader or a client generator would trip over, one line for each. */
    private static List<String> problems(JsonNode api) {
        var problems = new ArrayList<String>();
        if (api.at("/info/version").asString("").isBlank()) problems.add("info has no version");
        api.path("paths").forEachEntry((path, item) -> item.forEachEntry((method, operation) -> {
            Consumer<String> problem = text -> problems.add(method.toUpperCase(Locale.ROOT) + " " + path + ": " + text);
            if (path.contains("/exchange/")) problem.accept("an internal exchange is public");
            if (operation.path("summary").asString("").isBlank()) problem.accept("no summary");
            // springdoc numbers repeated method names in the order it finds them, so clients would see names move.
            if (operation.path("operationId").asString("").matches(".*_\\d+")
                    && !path.startsWith("/inbox/")) problem.accept("give it an operationId of its own");

            var statuses = operation.path("responses").propertyNames();
            if (statuses.stream().noneMatch(status -> status.matches("[23].."))) problem.accept("no success response");
            if (statuses.stream().noneMatch(status -> status.startsWith("4")) && !CANNOT_REFUSE.contains(method + " " + path))
                problem.accept("no 4xx response");
            if ((method.equals("post") || method.equals("put")) && !operation.has("requestBody")
                    && NO_BODY.stream().noneMatch(path::endsWith)) problem.accept("no request body");

            var declared = new TreeSet<String>();
            for (var parameter : operation.path("parameters")) {
                var name = parameter.path("name").asString("");
                if (parameter.path("in").asString("").equals("path")) declared.add(name);
                if (parameter.path("description").asString("").isBlank()) problem.accept(name + " has no description");
                if (name.equalsIgnoreCase("Authorization")) problem.accept("Authorization belongs to the security scheme");
            }
            var expected = PATH_PARAMETER.matcher(path).results().map(match -> match.group(1))
                    .collect(Collectors.toCollection(TreeSet::new));
            if (!declared.equals(expected)) problem.accept("path parameters are " + declared + ", not " + expected);
            operation.findValues("content").forEach(content -> content.propertyNames().stream()
                    .filter(type -> type.contains(",")).forEach(type -> problem.accept("bad media type " + type)));
            operation.findValues("type").stream().map(type -> type.asString("")).filter(type -> !TYPES.contains(type))
                    .forEach(type -> problem.accept("bad schema type " + type));
        }));
        return problems;
    }
}
