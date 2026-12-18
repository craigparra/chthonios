package org.chthonios.user.directory.iam;

import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.SourceUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IamDirectorySourceTest {

    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String AUDIENCE = "https://service-iam-v1.dev.chthonios.org";
    private static final String CLIENT_SECRET = "synthetic-directory-secret";
    private static final String ACCESS = "synthetic-access-token";
    private static final SourceConfiguration CONFIG = new SourceConfiguration("staff-iam",
            Map.of("client-id", "user-directory", "client-secret", CLIENT_SECRET));
    private static final String TOKEN = """
            {"access_token":"synthetic-access-token","token_type":"Bearer","expires_in":300}""";
    private static final String DIRECTORY = """
            [{"subject":"head","id":"file:head","displayName":"Head Person","email":"head@example.org",
              "serviceAccount":false},
             {"subject":"robot","id":"0b4f6c1e-9b1a-4f53-9a43-5d1f1d9e2a10","displayName":null,"email":null,
              "serviceAccount":true}]""";

    private record Call(String realm, String operation, String authorization, Map<String, ?> parameters) {
    }

    /** Answers each call in turn from a reply, or fails it. */
    private static final class StubIam extends Iam {
        private final List<Call> calls = new ArrayList<>();
        private final Function<Call, Reply> replies;

        StubIam(Function<Call, Reply> replies) {
            this.replies = replies;
        }

        @Override
        public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters) {
            Call call = new Call(realm, operation, authorization, parameters);
            calls.add(call);
            return replies.apply(call);
        }
    }

    private static Iam.Reply reply(int status, String body) {
        return new Iam.Reply(status, body == null ? null : JSON.readTree(body));
    }

    private static Function<Call, Iam.Reply> answering(int status, String directory) {
        return call -> call.operation().equals("token") ? reply(200, TOKEN) : reply(status, directory);
    }

    private static DirectorySource source(Iam iam) {
        return new IamDirectoryFactory(iam, AUDIENCE).create(CONFIG);
    }

    @Test
    void iamSourceScan() throws Exception {
        StubIam iam = new StubIam(answering(200, DIRECTORY));
        DirectorySource source = source(iam);
        assertEquals("staff-iam", source.name());

        DirectoryScan scan = source.scan("staff");

        assertEquals(List.of(), scan.groups());
        assertEquals(2, scan.principals().size());
        SourcePrincipal head = scan.principals().get(0);
        assertEquals("head", head.subject());
        assertEquals("file:head", head.anchor());
        assertEquals(PrincipalKind.PERSON, head.kind());
        assertEquals("Head Person", head.displayName());
        assertEquals("head@example.org", head.email());
        assertNull(head.manager());
        assertNull(head.title());
        SourcePrincipal robot = scan.principals().get(1);
        assertEquals("robot", robot.subject());
        assertEquals("0b4f6c1e-9b1a-4f53-9a43-5d1f1d9e2a10", robot.anchor());
        assertEquals(PrincipalKind.SERVICE, robot.kind());
        assertNull(robot.displayName());
        assertNull(robot.email());

        assertEquals(2, iam.calls.size());
        Call token = iam.calls.get(0);
        assertEquals("staff", token.realm());
        assertEquals("token", token.operation());
        assertEquals(Iam.basic("user-directory", CLIENT_SECRET), token.authorization());
        assertEquals(Map.of("grant_type", "client_credentials", "resource", AUDIENCE, "scope", "iam:directory"),
                token.parameters());
        Call directory = iam.calls.get(1);
        assertEquals("staff", directory.realm());
        assertEquals("directory", directory.operation());
        assertEquals(Iam.bearer(ACCESS), directory.authorization());
        assertEquals(Map.of(), directory.parameters());
    }

    @Test
    void anEmptyRealmIsAnEmptyScan() throws Exception {
        DirectoryScan scan = source(new StubIam(answering(200, "[]"))).scan("staff");
        assertTrue(scan.principals().isEmpty());
    }

    @Test
    void aRefusedOrFailedReplyIsUnavailableNeverEmpty() {
        String secretBody = "{\"error\":\"insufficient_scope\",\"error_description\":\"" + CLIENT_SECRET + "\"}";
        List<Function<Call, Iam.Reply>> failures = List.of(
                call -> reply(401, "{\"error\":\"invalid_client\"}"),
                call -> reply(200, "{\"token_type\":\"Bearer\"}"),
                call -> reply(200, "{\"access_token\":\"x\",\"token_type\":\"mac\",\"expires_in\":300}"),
                answering(403, secretBody),
                answering(503, "{\"error\":\"temporarily_unavailable\"}"),
                answering(200, null),
                answering(200, "{\"subject\":\"head\"}"),
                answering(200, "[{\"subject\":\"head\",\"serviceAccount\":false}]"),
                answering(200, "[{\"subject\":\"\",\"id\":\"file:x\",\"serviceAccount\":false}]"),
                answering(200, "[{\"subject\":\"head\",\"id\":\"file:head\",\"serviceAccount\":\"no\"}]"),
                answering(200, "[{\"subject\":\"head\",\"id\":\"file:head\",\"displayName\":7,"
                        + "\"serviceAccount\":false}]"),
                answering(200, "[{\"subject\":\"head\",\"id\":\"file:head\",\"serviceAccount\":false},"
                        + "{\"subject\":\"head\",\"id\":\"file:other\",\"serviceAccount\":false}]"),
                answering(200, "[\"" + CLIENT_SECRET + "\"]"),
                call -> {
                    throw new IllegalStateException("The reply is not JSON");
                });
        for (Function<Call, Iam.Reply> failure : failures) {
            SourceUnavailableException e = assertThrows(SourceUnavailableException.class,
                    () -> source(new StubIam(failure)).scan("staff"));
            assertFalse(e.getMessage().contains(CLIENT_SECRET));
            assertFalse(e.getMessage().contains(ACCESS));
            assertFalse(e.getMessage().contains("head"));
        }
    }

    @Test
    void aCallThatThrowsIsUnavailable() {
        Iam failing = new Iam() {
            @Override
            public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters)
                    throws Exception {
                throw new IOException("IAM request failed");
            }
        };
        assertThrows(SourceUnavailableException.class, () -> source(failing).scan("staff"));

        Iam interrupted = new Iam() {
            @Override
            public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters)
                    throws Exception {
                throw new InterruptedException("IAM request interrupted");
            }
        };
        try {
            assertThrows(SourceUnavailableException.class, () -> source(interrupted).scan("staff"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void theFactoryNeedsAClientAndNeverQuotesItsSecret() {
        IamDirectoryFactory factory = new IamDirectoryFactory(new StubIam(answering(200, "[]")), AUDIENCE);
        assertEquals("iam", factory.type());
        for (Map<String, String> settings : List.<Map<String, String>>of(
                Map.of(),
                Map.of("client-id", "user-directory"),
                Map.of("client-secret", CLIENT_SECRET),
                Map.of("client-id", " ", "client-secret", CLIENT_SECRET),
                Map.of("client-id", "user-directory", "client-secret", " "),
                Map.of("client-id", "user\u0000directory", "client-secret", CLIENT_SECRET))) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> factory.create(new SourceConfiguration("staff-iam", settings)));
            assertFalse(e.getMessage().contains(CLIENT_SECRET));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new IamDirectoryFactory(new StubIam(answering(200, "[]")), " ").create(CONFIG));
        assertFalse(factory.create(CONFIG).toString().contains(CLIENT_SECRET));
    }

    @Test
    void theAutoConfigurationOffersTheIamType() {
        StubIam iam = new StubIam(answering(200, "[]"));
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(IamDirectoryConfiguration.class))
                // A registered instance is not autowired, so the stub needs none of the bus client's collaborators.
                .withInitializer(context -> context.getBeanFactory().registerSingleton("iamClient", iam))
                .withPropertyValues("chthonios.service.iam.audience=https://iam.example.org")
                .run(context -> {
                    DirectorySourceFactory factory = context.getBean(DirectorySourceFactory.class);
                    assertEquals("iam", factory.type());
                    factory.create(CONFIG).scan("staff");
                    assertEquals("https://iam.example.org", iam.calls.getFirst().parameters().get("resource"));
                });
    }
}
