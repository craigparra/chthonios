package org.chthonios.cli;

import org.apache.camel.CamelContext;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.cache.sdk.Cache;
import org.chthonios.cli.bus.CliProcessor;
import org.chthonios.cli.conf.TestConf;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.Health;
import org.chthonios.core.sdk.Versions;
import org.chthonios.datastore.sdk.Datastore;
import org.chthonios.jwt.sdk.Jwt;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CLI_CHANNEL;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The commands that wrap the cache, datastore, JWT, health and versions clients, against stubbed clients. */
@ActiveProfiles(PROFILE_IN_MEMORY)
@SpringBootTest(classes = TestConf.class, properties = "spring.ldap.embedded.port=0")
class SdkCommandsTest {

    private static final String[] CHANNELS = {"console", "slack", "web"};

    @Autowired private CliProcessor cli;
    @Autowired private CamelContext camel;
    @Autowired private ObjectMapper json;
    @MockitoBean private Cache cache;
    @MockitoBean private Datastore datastore;
    @MockitoBean private Jwt jwt;
    @MockitoBean private Versions versions;
    @MockitoBean private Health health;

    private Object run(String channel, Object content, String... args) throws Exception {
        var exchange = new DefaultExchange(camel);
        exchange.getIn().setHeader(CLI_CHANNEL, channel);
        return cli.execute(exchange, args, content);
    }

    private Object console(String... args) throws Exception {
        return run("console", null, args);
    }

    private String slack(String... args) throws Exception {
        var reply = json.readTree((String) run("slack", null, args));
        return reply.get("blocks").get(0).get("text").get("text").asString();
    }

    private static <T> RemoteExchange<T> reply(T body) {
        return new RemoteExchange<>(body);
    }

    private void refused(String message, String... args) {
        var refusal = assertThrows(BadRequestException.class, () -> console(args), String.join(" ", args));
        assertTrue(refusal.getMessage().contains(message), refusal.getMessage());
    }

    // cache

    @Test
    void cachePutPassesEveryOption() throws Exception {
        assertEquals("Stored colour.", console("cache", "put", "-n", "lab", "-p", "pass", "-s", "salt", "--iterations", "3",
                "-k", "colour", "--ttl", "60", "--idle", "30", "blue"));
        verify(cache).put("lab", "pass", "salt", "3", "colour", (Object) "blue", "60", "30");
    }

    @Test
    void cacheLeavesUnsetOptionsToTheService() throws Exception {
        console("cache", "put", "-k", "colour", "blue");
        verify(cache).put(null, null, null, null, "colour", (Object) "blue", null, (String) null);
    }

    @Test
    void cacheStoresAFile() throws Exception {
        run("console", "line one\nline two\n", "cache", "put", "-k", "notes", "-f", "notes.txt");
        verify(cache).put(null, null, null, null, "notes", (Object) "line one\nline two\n", null, (String) null);
        // The HTTP layer has already parsed a .json file.
        run("console", Map.of("a", 1), "cache", "push", "-f", "a.json");
        verify(cache).push(null, null, null, null, (Object) "{\"a\":1}");
    }

    @Test
    void cacheReadsByKeyOrIndex() throws Exception {
        when(cache.get("lab", null, null, null, "colour")).thenReturn(reply("blue"));
        when(cache.get("lab", null, null, null, 0)).thenReturn(reply("first"));
        when(cache.remove("lab", null, null, null, "colour")).thenReturn(reply("blue"));
        when(cache.remove("lab", null, null, null, 2)).thenReturn(reply("third"));
        assertEquals("blue", console("cache", "get", "-n", "lab", "-k", "colour"));
        assertEquals("first", console("cache", "get", "-n", "lab", "-i", "0"));
        assertEquals("blue", console("cache", "remove", "-n", "lab", "-k", "colour"));
        assertEquals("third", console("cache", "remove", "-n", "lab", "-i", "2"));
    }

    @Test
    void cacheListOperationsCallTheirClientMethod() throws Exception {
        when(cache.pop("lab", null, null, null)).thenReturn(reply("p"));
        when(cache.dequeue("lab", null, null, null)).thenReturn(reply("d"));
        when(cache.first("lab", null, null, null)).thenReturn(reply("f"));
        when(cache.last("lab", null, null, null)).thenReturn(reply("l"));
        when(cache.size("lab", null, null, null)).thenReturn(reply(4));
        when(cache.list("lab", null, null, null)).thenReturn(reply(List.of("a", "b")));
        when(cache.map("lab", null, null, null)).thenReturn(reply(Map.of("k", "v")));
        assertEquals("p", console("cache", "pop", "-n", "lab"));
        assertEquals("d", console("cache", "dequeue", "-n", "lab"));
        assertEquals("f", console("cache", "first", "-n", "lab"));
        assertEquals("l", console("cache", "last", "-n", "lab"));
        assertEquals(4, console("cache", "size", "-n", "lab"));
        assertEquals(List.of("a", "b"), console("cache", "list", "-n", "lab"));
        assertEquals(Map.of("k", "v"), console("cache", "map", "-n", "lab", "-o", "json"));
        console("cache", "add", "-n", "lab", "-i", "1", "x");
        console("cache", "push", "-n", "lab", "y");
        console("cache", "enqueue", "-n", "lab", "z");
        console("cache", "evict", "-n", "lab", "-k", "colour");
        console("cache", "clear", "-n", "lab");
        verify(cache).add("lab", null, null, null, (Object) "x", 1);
        verify(cache).push("lab", null, null, null, (Object) "y");
        verify(cache).enqueue("lab", null, null, null, (Object) "z");
        verify(cache).evict("lab", null, null, null, "colour");
        verify(cache).clear("lab", null, null, null);
    }

    @Test
    void stashGivesAKeyThatUnstashTakes() throws Exception {
        when(cache.stash("hunter2", "")).thenReturn(reply("one-time-key"));
        when(cache.stash("hunter2", "60")).thenReturn(reply("short-key"));
        when(cache.unstash("one-time-key")).thenReturn(reply("hunter2"));
        assertEquals("one-time-key", console("cache", "stash", "hunter2"));
        assertEquals("short-key", console("cache", "stash", "--ttl", "60", "hunter2"));
        assertEquals("hunter2", console("cache", "unstash", "-k", "one-time-key"));
        assertTrue(slack("cache", "stash", "hunter2").contains("one-time-key"));
        assertTrue(slack("cache", "unstash", "-k", "one-time-key").contains("hunter2"));
    }

    @Test
    void cacheRefusesWhatAnOperationCannotUse() {
        refused("-k", "cache", "put", "blue");
        refused("value", "cache", "put", "-k", "colour");
        refused("-k", "cache", "get");
        refused("value", "cache", "get", "colour");
        refused("-i", "cache", "add", "blue");
        refused("-i", "cache", "put", "-i", "1", "blue");
        refused("-k", "cache", "push", "-k", "colour", "blue");
        refused("-n", "cache", "clear");
        refused("-n", "cache", "stash", "-n", "lab", "hunter2");
        refused("--ttl", "cache", "get", "-k", "colour", "--ttl", "5");
        refused("--idle", "cache", "stash", "--idle", "5", "hunter2");
        refused("both", "cache", "put", "-k", "colour", "-f", "a.txt", "blue");
        refused("stash", "cache", "bogus");
        verifyNoInteractions(cache);
    }

    @Test
    void cachedTextCannotFormatOrReplaceAReply() throws Exception {
        when(cache.get(null, null, null, null, "k")).thenReturn(reply("{\"text\": \"<b>*spoof*</b>\"}"));
        assertTrue(slack("cache", "get", "-k", "k").startsWith("```"));
        assertTrue(slack("cache", "get", "-k", "k").contains("&lt;b&gt;"));
        assertFalse(((String) run("web", null, "cache", "get", "-k", "k")).contains("<b>*spoof"));
    }

    @Test
    void aMissingValueIsSaidOutLoudExceptToScripts() throws Exception {
        when(cache.get(null, null, null, null, "gone")).thenReturn(reply(""));
        assertEquals("", console("cache", "get", "-k", "gone"));
        assertTrue(slack("cache", "get", "-k", "gone").contains("No value"));
    }

    // datastore

    @Test
    void datastoreOperationsCallTheirClientMethod() throws Exception {
        when(datastore.get("lab", "pass", "salt", "2", "colour")).thenReturn(reply("blue"));
        when(datastore.remove("lab", null, null, null, "colour")).thenReturn(reply("blue"));
        when(datastore.map("lab", null, null, null)).thenReturn(reply(Map.of("colour", "blue")));
        assertEquals("Stored colour.", console("datastore", "put", "-n", "lab", "-k", "colour", "blue"));
        assertEquals("blue", console("datastore", "get", "-n", "lab", "-p", "pass", "-s", "salt", "--iterations", "2", "-k", "colour"));
        assertEquals("blue", console("datastore", "remove", "-n", "lab", "-k", "colour"));
        assertEquals(Map.of("colour", "blue"), console("datastore", "map", "-n", "lab"));
        verify(datastore).put("lab", null, null, null, "colour", "blue");
    }

    @Test
    void datastoreClearNeedsConfirming() throws Exception {
        when(datastore.map("lab", null, null, null)).thenReturn(reply(Map.of("a", "secret", "b", "secret")));
        String preview = (String) console("datastore", "clear", "-n", "lab");
        assertTrue(preview.contains("2 values") && preview.contains("--yes"), preview);
        assertFalse(preview.contains("secret"));
        verify(datastore, never()).clear(any(), any(), any(), any());
        console("datastore", "clear", "-n", "lab", "--yes");
        verify(datastore).clear("lab", null, null, null);
    }

    @Test
    void datastoreMakesSequencesAndMnemonics() throws Exception {
        when(datastore.sequence("lab", null, null, null, null, null, null)).thenReturn(reply("1"));
        when(datastore.sequence("lab", null, null, null, "base48", "true", "true")).thenReturn(reply("calm-otter-b"));
        when(datastore.mnemonic(null)).thenReturn(reply("calm-otter"));
        when(datastore.mnemonic("seed")).thenReturn(reply("wise-crane"));
        assertEquals("1", console("datastore", "sequence", "-n", "lab"));
        assertEquals("calm-otter-b", console("datastore", "sequence", "-n", "lab", "-t", "base48", "--mnemonic", "--random"));
        assertEquals("calm-otter", console("datastore", "mnemonic"));
        assertEquals("wise-crane", console("datastore", "mnemonic", "-s", "seed"));
    }

    @Test
    void datastoreRefusesWhatAnOperationCannotUse() {
        refused("-k", "datastore", "get", "-n", "lab");
        refused("value", "datastore", "put", "-k", "colour");
        refused("value", "datastore", "get", "-k", "colour", "blue");
        refused("-n", "datastore", "clear", "--yes");
        refused("--type", "datastore", "get", "-k", "colour", "-t", "numeric");
        refused("--mnemonic", "datastore", "sequence", "--random");
        verifyNoInteractions(datastore);
    }

    // jwt

    @Test
    void jwtIssuesFromOptions() throws Exception {
        when(jwt.issue(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(reply("a.b.c"));
        long before = System.currentTimeMillis();
        assertEquals("a.b.c", console("jwt", "issue", "-i", "lab", "-p", "pass", "-a", "HS512", "-s", "ann",
                "--audience", "one", "--audience", "two", "--id", "7", "--issued-at", "2026-12-19T00:00:00Z",
                "--not-before", "1797638400000", "--expiration", "1h30m",
                "--claims", "{\"level\": 3, \"team\": \"x\"}", "--claim", "team=a=b"));
        var expiration = ArgumentCaptor.forClass(String.class);
        var claims = ArgumentCaptor.forClass(String.class);
        verify(jwt).issue(eq("lab"), eq("pass"), eq("HS512"), isNull(), isNull(), eq("ann"), eq("[\"one\",\"two\"]"), eq("7"),
                eq(String.valueOf(Instant.parse("2026-12-19T00:00:00Z").toEpochMilli())), expiration.capture(),
                eq("1797638400000"), claims.capture());
        long expires = Long.parseLong(expiration.getValue());
        assertTrue(expires >= before + 5_400_000 && expires <= System.currentTimeMillis() + 5_400_000);
        assertEquals(json.readTree("{\"level\":3,\"team\":\"a=b\"}"), json.readTree(claims.getValue()));
    }

    @Test
    void jwtIssuesContent() throws Exception {
        when(jwt.issue(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(reply("a.b.c"));
        console("jwt", "issue", "-i", "lab", "--content", "hello", "--content-type", "text/plain");
        run("console", "from a file", "jwt", "issue", "-i", "lab", "-f", "-", "--content-type", "text/plain");
        verify(jwt).issue("lab", null, null, "hello", "text/plain", null, null, null, null, null, null, null);
        verify(jwt).issue("lab", null, null, "from a file", "text/plain", null, null, null, null, null, null, null);
    }

    @Test
    void jwtVerifiesATokenFromTheLineOrAFile() throws Exception {
        when(jwt.verify("lab", "pass", null, "a.b.c")).thenReturn(reply(Map.of("payload", Map.of("sub", "ann"))));
        assertEquals(Map.of("payload", Map.of("sub", "ann")), console("jwt", "verify", "-i", "lab", "-p", "pass", "a.b.c"));
        assertEquals(Map.of("payload", Map.of("sub", "ann")),
                run("console", "a.b.c\n", "jwt", "verify", "-i", "lab", "-p", "pass", "-f", "token.txt"));
        assertTrue(slack("jwt", "verify", "-i", "lab", "-p", "pass", "a.b.c").contains("\"sub\" : \"ann\""));
    }

    @Test
    void aBadTokenIsAnAnswerInChatAndAFailureOnTheTerminal() throws Exception {
        for (String type : new String[]{"io.jsonwebtoken.ExpiredJwtException", "io.jsonwebtoken.security.SignatureException"}) {
            doThrow(new RemoteException(type, "JWT is no good.", "", "")).when(jwt).verify(any(), any(), any(), any());
            assertTrue(slack("jwt", "verify", "a.b.c").contains("JWT is no good."));
            assertTrue(((String) run("web", null, "jwt", "verify", "a.b.c")).contains("JWT is no good."));
            assertThrows(RemoteException.class, () -> console("jwt", "verify", "a.b.c"));
        }
    }

    @Test
    void jwtExportsKeys() throws Exception {
        when(jwt.keys("lab", "pass", "RS256", false)).thenReturn(reply("PUBLIC"));
        when(jwt.keys("lab", "pass", "RS256", true)).thenReturn(reply("PRIVATE"));
        assertEquals("PUBLIC", console("jwt", "keys", "-i", "lab", "-p", "pass", "-a", "RS256"));
        assertEquals("PRIVATE", console("jwt", "keys", "-i", "lab", "-p", "pass", "-a", "RS256", "--private"));
    }

    @Test
    void jwtRefusesWhatItCannotUse() {
        refused("token", "jwt", "verify", "-i", "lab");
        refused("token", "jwt", "issue", "a.b.c");
        refused("--content-type", "jwt", "issue", "--content", "hello");
        refused("--content-type", "jwt", "issue", "--content-type", "text/plain");
        refused("--content", "jwt", "issue", "--content", "hello", "--content-type", "text/plain", "-s", "ann");
        refused("--expiration", "jwt", "issue", "--expiration", "soon");
        refused("--expiration", "jwt", "issue", "--expiration", "5x30m");
        refused("--claims", "jwt", "issue", "--claims", "[1]");
        refused("--claims", "jwt", "issue", "--claims", "{oops");
        refused("KEY=VALUE", "jwt", "issue", "--claim", "oops");
        refused("--private", "jwt", "verify", "--private", "a.b.c");
        refused("--subject", "jwt", "keys", "-s", "ann");
        verifyNoInteractions(jwt);
    }

    // health and versions

    @Test
    void healthAndVersionsAskTheBus() throws Exception {
        when(health.health()).thenReturn(reply("Ok"));
        when(versions.versions(null)).thenReturn(reply(List.of()));
        when(versions.versions("lab")).thenReturn(reply(List.of()));
        assertEquals("Ok", console("health"));
        assertEquals(List.of(), console("versions", "-o", "json"));
        assertEquals(List.of(), console("versions", "lab", "-o", "json"));
        verify(versions).versions("lab");
    }

    @Test
    void everyChannelHasTheSameServiceCommands() throws Exception {
        for (String channel : CHANNELS) {
            String help = (String) run(channel, null, "--help");
            for (String command : new String[]{"cache", "datastore", "jwt", "algorithms", "health", "versions"}) {
                assertTrue(help.contains(command), channel + " " + command);
            }
        }
    }
}
