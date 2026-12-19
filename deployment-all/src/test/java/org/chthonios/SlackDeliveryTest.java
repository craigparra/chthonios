package org.chthonios;

import com.sun.net.httpserver.HttpServer;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.core.model.message.MessageInput;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.message.conf.MessageCatalog;
import org.chthonios.message.resolve.MessageResolver;
import org.chthonios.message.service.DeliveryExecutor;
import org.chthonios.message.service.DeliveryPlanner;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.junit.jupiter.api.Assertions.*;

@Tag("system")
class SlackDeliveryTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String REFUSAL = "{\"ok\":false,\"error\":\"private-error\"}";

    private ConfigurableApplicationContext start(int port, Path home) {
        var env = new MockEnvironment();
        for (String workspace : List.of("engineering", "corporate")) {
            String provider = "chthonios.service.message.transports.im.providers." + workspace + ".";
            String adapter = "chthonios.adapter.http.adapters.slack-" + workspace + ".";
            env.setProperty(provider + "type", "slack");
            env.setProperty(provider + "adapter", "slack-" + workspace);
            env.setProperty(adapter + "base-url", "http://127.0.0.1:" + port);
            env.setProperty(adapter + "base-path", "/api");
            env.setProperty(adapter + "headers.Authorization", "Bearer synthetic-" + workspace);
        }
        return new SpringApplicationBuilder(org.chthonios.http.Application.class, MessageCatalog.class,
                MessageResolver.class, DeliveryPlanner.class, DeliveryExecutor.class).environment(env).run(
                "--spring.config.location=classpath:/application-standalone.properties",
                "--spring.profiles.active=standalone", "--server.address=127.0.0.1", "--server.port=0",
                "--management.server.address=127.0.0.1", "--management.server.port=0",
                "--spring.autoconfigure.exclude=org.springframework.boot.ldap.autoconfigure.LdapAutoConfiguration",
                "--spring.artemis.mode=embedded", "--spring.artemis.embedded.persistent=false",
                "--spring.artemis.embedded.data-directory=" + home, "--spring.artemis.embedded.server-id=" + port,
                "--chthonios.home=" + home, "--chthonios.passphrase=test-only", "--chthonios.cluster.passphrase=test-peer",
                "--chthonios.service.health.category=HTTP", "--chthonios.service.versions.audience=deployment",
                "--chthonios.service.replyto.suffix=node.1");
    }

    @Test void perChannelWorkspaceIsolation(@TempDir Path home) throws Exception {
        var backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var callsDuringPreparation = new AtomicInteger();
        var bodies = new ConcurrentHashMap<String, JsonNode>();
        var auth = new ConcurrentHashMap<String, String>();
        backend.createContext("/", exchange -> {
            try (exchange) {
                callsDuringPreparation.incrementAndGet();
                var headers = exchange.getRequestHeaders();
                if (!exchange.getRequestURI().toString().equals("/api/chat.postMessage")
                        || !exchange.getRequestMethod().equals("POST") || headers.containsKey(CORRELATION_ID)
                        || !"application/json".equals(headers.getFirst("Content-Type"))) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                var body = JSON.readTree(exchange.getRequestBody());
                String channel = body.get("channel").stringValue();
                bodies.put(channel, body);
                auth.put(channel, headers.getFirst("Authorization"));
                String response = switch (channel) {
                    case "C01" -> "{\"ok\":true,\"ts\":\"1700000000.000042\"}";
                    case "C02" -> REFUSAL;
                    default -> "{";
                };
                byte[] bytes = response.getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        backend.start();
        try (var app = start(backend.getAddress().getPort(), home)) {
            var request = MessageInput.decode("""
                    {"content":"Ready","transports":{"im":{"to":["C01","C02"],"providers":{
                      "engineering":{"threadTs":"1700000000.000001","blocks":[{"type":"divider"}]},
                      "corporate":{"content":"Released","to":["C03"]}
                    }}}}
                    """.getBytes(UTF_8), "application/json");
            var branches = app.getBean(MessageResolver.class).resolve(request,
                    Map.of("x-chth-message-im-providers", "engineering,corporate"), "request-1");
            var prepared = app.getBean(DeliveryPlanner.class).plan(branches);
            assertEquals(0, callsDuringPreparation.get());
            var plan = app.getBean(DeliveryExecutor.class).execute(prepared).deliveries();
            assertEquals(3, plan.size());
            var statuses = plan.stream().map(DeliveryResult::status).toList();
            assertEquals(List.of("accepted", "failed", "unknown"), statuses);
            assertEquals("1700000000.000042", plan.getFirst().reference());
            assertEquals("rejected", plan.get(1).error());
            assertEquals(3, callsDuringPreparation.get());
            assertEquals(Map.of("C01", "Bearer synthetic-engineering", "C02", "Bearer synthetic-engineering",
                    "C03", "Bearer synthetic-corporate"), auth);
            for (String channel : List.of("C01", "C02")) {
                assertEquals("Ready", bodies.get(channel).get("text").stringValue());
                assertEquals("1700000000.000001", bodies.get(channel).get("thread_ts").stringValue());
                assertEquals("divider", bodies.get(channel).at("/blocks/0/type").stringValue());
            }
            var corporateBody = bodies.get("C03");
            assertEquals("Released", corporateBody.get("text").stringValue());
            assertFalse(corporateBody.has("thread_ts"));
            assertFalse(corporateBody.has("blocks"));

            var raw = new HttpRequestContext(Map.of("Content-Type", "application/json"), null, "POST",
                    "/chat.postMessage", null).withJson(bodies.get("C02"));
            var reply = app.getBean(HttpAdapters.class).request("slack-engineering", raw, "request-2").getBody();
            assertEquals(200, reply.status());
            assertEquals(JSON.readTree(REFUSAL), reply.body());

            var override = MessageInput.decode("""
                    {"content":"🚀 \\"ready\\"\\n雪","transports":{"im":{
                      "to":["C04"],"blocks":[{"type":"divider"}],
                      "providers":{"engineering":{"blocks":[
                        {"type":"section","text":{"type":"plain_text","text":"\\u96ea"}}
                      ]}}
                    }}}
                    """.getBytes(UTF_8), "application/json");
            var resolved = app.getBean(MessageResolver.class).resolve(override, Map.of(), "request-3");
            app.getBean(DeliveryExecutor.class).execute(app.getBean(DeliveryPlanner.class).plan(resolved));
            var overridden = bodies.get("C04");
            assertEquals("🚀 \"ready\"\n雪", overridden.get("text").stringValue());
            assertEquals(1, overridden.get("blocks").size());
            assertEquals("雪", overridden.at("/blocks/0/text/text").stringValue());
            assertEquals(5, callsDuringPreparation.get());
        } finally {
            backend.stop(0);
        }
    }
}
