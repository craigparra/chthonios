package org.chthonios;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.chthonios.core.model.notify.NotifyContent;
import org.chthonios.core.model.notify.NotifyRequest;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Notifications;
import org.chthonios.core.sdk.Users;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.test.util.TestSocketUtils;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.CookieManager;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.NOTIFY_STATUS;
import static org.chthonios.core.bus.Headers.USER_STATUS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Microsoft Teams composed into the bundle: alice signs in to IAM through Entra, links Teams with the object ID IAM
 * recorded then, and a notification reaches her personal chat. One loopback HTTPS server stands in for Entra, Graph
 * and the Bot Framework connector; everything on this side of them is real.
 */
@Tag("system")
@Isolated("Replaces the JVM's trust store, default TLS context and proxy selector")
class TeamsCompositionTest {
    private static final String IAM = "https://service-iam-v1.dev.chthonios.org";
    private static final String USER = "https://service-user-v1.dev.chthonios.org";
    private static final String PEOPLE = "ou=people,dc=dev,dc=chthonios,dc=org";
    private static final String CLIENTS = "chthonios.service.iam.realms.default.clients";
    private static final String TYPE = "billing/outage";
    private static final String TEXT = "Billing is down";
    private static final String ENTRA_HOST = "login.microsoftonline.com";
    private static final String TENANT = "11111111-2222-4333-8444-555555555555";
    private static final String ISSUER = "https://" + ENTRA_HOST + "/" + TENANT + "/v2.0";
    private static final String TOKEN = "/" + TENANT + "/oauth2/v2.0/token";
    private static final String OID = "0f8fad5b-d9cb-469f-a165-70867728950e";
    private static final String BOT = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
    private static final String CATALOG = "0240a368-25e0-4569-8ebe-13601cb55a18";
    private static final String CHAT = "19:" + BOT + "_" + OID + "@unq.gbl.spaces";
    private static final String APPS = "/v1.0/users/" + OID + "/teamwork/installedApps";
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String LDIF = shipped() + "\n\n" + """
            dn: uid=alice,%1$s
            objectclass: top
            objectclass: person
            objectclass: organizationalPerson
            objectclass: inetOrgPerson
            cn: Alice Anderson
            sn: Anderson
            uid: alice
            displayName: Alice Anderson
            employeeNumber: 1001
            userPassword: alice-only

            dn: uid=bob,%1$s
            objectclass: top
            objectclass: person
            objectclass: organizationalPerson
            objectclass: inetOrgPerson
            cn: Bob Brown
            sn: Brown
            uid: bob
            displayName: Bob Brown
            employeeNumber: 1002
            userPassword: bob-only
            """.formatted(PEOPLE);

    @TempDir Path home;

    private static String shipped() {
        try (var ldif = TeamsCompositionTest.class.getResourceAsStream("/ldap/chthonios.ldif")) {
            return new String(Objects.requireNonNull(ldif, "shipped LDIF").readAllBytes(), UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void notifyIntoTeams() throws Exception {
        var key = new RSAKeyGenerator(2048).keyID("entra").generate();
        var store = certificate();
        var microsoft = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().dynamicHttpsPort()
                .http2TlsDisabled(true).keystorePath(store.toString()).keystoreType("PKCS12")
                .keystorePassword("fixture").keyManagerPassword("fixture"));
        microsoft.start();
        try (var tls = new Microsoft(store, microsoft.httpsPort())) {
            stubMicrosoft(microsoft, key);
            int port = TestSocketUtils.findAvailableTcpPort();
            try (var bundle = bundle(port, "https://127.0.0.1:" + microsoft.httpsPort())) {
                var iam = bundle.getBean(Iam.class);
                var users = bundle.getBean(Users.class);
                awaitDirectory(users, bearer(iam, "user-notify", "user-notify-dev-secret", "user:resolve"));
                var alice = bearer(iam, "alice", "alice-only", "user:self");
                var bob = bearer(iam, "bob", "bob-only", "user:self");

                refused(link(port, alice));
                signInThroughEntra(microsoft, key, "http://localhost:" + port);
                // Her link to Entra comes from that sign-in alone, and nobody else gains one.
                var linked = link(port, alice);
                assertEquals(200, linked.statusCode(), linked.body());
                var view = JSON.readTree(linked.body());
                assertEquals("teams", view.required("instance").stringValue());
                assertEquals("attribute", view.required("method").stringValue());
                assertEquals("verified", view.required("status").stringValue());
                refused(link(port, bob));

                // alice opted out, which the critical floor overrides.
                var saved = users.savePreferences(0, new UserPreferences(
                        Map.of(TYPE, new TypePreference(List.of(), true)), 0), alice);
                assertEquals("200", saved.getHeader(USER_STATUS));
                var reply = bundle.getBean(Notifications.class).notify(new NotifyRequest(TYPE, "critical",
                                new NotifyContent(TEXT, Map.of()), List.of("alice"), List.of()),
                        bearer(iam, "chthonios", "chthonios", "user:notify"));
                assertEquals("200", reply.getHeader(NOTIFY_STATUS));
                var report = reply.getBody();
                assertNotNull(report);
                assertEquals(1, report.recipients().size());
                var recipient = report.recipients().getFirst();
                assertEquals("alice", recipient.subject());
                assertEquals(List.of(), recipient.skipped());
                assertFalse(recipient.floorUnmet());
                assertEquals(1, recipient.deliveries().size());
                var line = recipient.deliveries().getFirst();
                assertEquals("im", line.transport());
                assertEquals("teams", line.provider());
                assertEquals("accepted", line.status(), () -> "error " + line.error());
                assertTrue(report.successful());
            }
        } finally {
            microsoft.stop();
        }
        // One activity anywhere, in alice's own chat, sent with the connector's token rather than Graph's.
        microsoft.verify(1, postRequestedFor(urlPathMatching("/teams/v3/conversations/.*")));
        microsoft.verify(1, postRequestedFor(urlPathEqualTo("/teams/v3/conversations/" + CHAT + "/activities"))
                .withHeader("Authorization", equalTo("Bearer connector-token"))
                .withRequestBody(equalToJson(JSON.createObjectNode().put("type", "message").put("text", TEXT).toString())));
        microsoft.verify(1, postRequestedFor(urlPathEqualTo(APPS))
                .withHeader("Authorization", equalTo("Bearer graph-token")));
    }

    /** Nobody vouches for the caller's Entra account. */
    private static void refused(HttpResponse<String> reply) {
        assertEquals(409, reply.statusCode());
        assertEquals("{\"code\":\"no-vouched-identity\"}", reply.body());
    }

    private static HttpResponse<String> link(int port, Map<String, String> caller) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + port + "/user/me/links/teams/attribute"))
                    .timeout(Duration.ofSeconds(30)).header("Authorization", caller.get("Authorization"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    /** alice chooses Entra on IAM's sign-in page; Entra authenticates her and sends the browser back with a code. */
    private static void signInThroughEntra(WireMockServer entra, RSAKey key, String origin) throws Exception {
        try (var browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            var page = browse(browser, origin + "/iam/realms/default/login");
            assertEquals(200, page.statusCode(), page.body());
            var choice = Pattern.compile("href=\"([^\"]+/providers/entra[^\"]+)\"").matcher(page.body());
            assertTrue(choice.find(), "IAM offers Entra");
            var authorize = location(browse(browser, origin + choice.group(1).replace("&amp;", "&")));
            assertTrue(authorize.startsWith("https://" + ENTRA_HOST + "/" + TENANT + "/oauth2/v2.0/authorize?"));
            assertEquals("openid profile", param(authorize, "scope"));

            var now = Instant.now();
            var idToken = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                    new JWTClaimsSet.Builder().issuer(ISSUER).subject("pairwise-alice").audience("iam")
                            .issueTime(Date.from(now.minusSeconds(30))).expirationTime(Date.from(now.plusSeconds(120)))
                            .claim("nonce", param(authorize, "nonce")).claim("tid", TENANT).claim("oid", OID)
                            .claim("employee_number", "1001").build());
            idToken.sign(new RSASSASigner(key));
            entra.stubFor(post(TOKEN).withRequestBody(containing("grant_type=authorization_code"))
                    .withRequestBody(containing("code=synthetic-code")).withRequestBody(containing("code_verifier="))
                    .willReturn(okJson(JSON.createObjectNode().put("token_type", "Bearer").put("access_token", "unused")
                            .put("id_token", idToken.serialize()).toString())));
            var signedIn = location(browse(browser, param(authorize, "redirect_uri") + "?code=synthetic-code&state="
                    + param(authorize, "state")));
            assertTrue(signedIn.endsWith("/iam/realms/default/login"), "IAM accepts the sign-in: " + signedIn);
        }
    }

    private static HttpResponse<String> browse(HttpClient browser, String url) throws Exception {
        return browser.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String location(HttpResponse<String> response) {
        assertEquals(303, response.statusCode(), response.body());
        return response.headers().firstValue("Location").orElseThrow();
    }

    private static String param(String url, String name) {
        var matcher = Pattern.compile("[?&]" + name + "=([^&]+)").matcher(url);
        assertTrue(matcher.find(), name);
        return URLDecoder.decode(matcher.group(1), UTF_8);
    }

    /** Entra's metadata and app-only tokens, a Graph where the app is not installed for alice yet, and the connector. */
    private static void stubMicrosoft(WireMockServer server, RSAKey key) {
        String tenant = "https://" + ENTRA_HOST + "/" + TENANT;
        server.stubFor(get("/" + TENANT + "/v2.0/.well-known/openid-configuration")
                .willReturn(okJson(JSON.createObjectNode().put("issuer", ISSUER)
                        .put("authorization_endpoint", tenant + "/oauth2/v2.0/authorize")
                        .put("token_endpoint", tenant + "/oauth2/v2.0/token")
                        .put("jwks_uri", tenant + "/discovery/v2.0/keys").toString())));
        server.stubFor(get("/" + TENANT + "/discovery/v2.0/keys")
                .willReturn(okJson("{\"keys\":[" + key.toPublicJWK() + "]}")));
        Map.of("https%3A%2F%2Fgraph.microsoft.com%2F.default", "graph-token",
                "https%3A%2F%2Fapi.botframework.com%2F.default", "connector-token").forEach((scope, token) ->
                server.stubFor(post(TOKEN).withRequestBody(containing("grant_type=client_credentials"))
                        .withRequestBody(containing("client_id=" + BOT))
                        .withRequestBody(containing("client_secret=bot-only"))
                        .withRequestBody(containing("scope=" + scope))
                        .willReturn(okJson("{\"token_type\":\"Bearer\",\"expires_in\":3600,\"access_token\":\""
                                + token + "\"}"))));

        var graph = equalTo("Bearer graph-token");
        var mine = equalTo("teamsApp/id eq '" + CATALOG + "'");
        server.stubFor(get(urlPathEqualTo(APPS)).inScenario("app").whenScenarioStateIs(STARTED)
                .withHeader("Authorization", graph).withQueryParam("$filter", mine)
                .willReturn(okJson("{\"value\":[]}")));
        server.stubFor(post(urlPathEqualTo(APPS)).inScenario("app").withHeader("Authorization", graph)
                .withRequestBody(containing(CATALOG)).willReturn(aResponse().withStatus(201))
                .willSetStateTo("installed"));
        server.stubFor(get(urlPathEqualTo(APPS)).inScenario("app").whenScenarioStateIs("installed")
                .withHeader("Authorization", graph).withQueryParam("$filter", mine)
                .willReturn(okJson("{\"value\":[{\"id\":\"aW5zdGFsbGF0aW9u\"}]}")));
        server.stubFor(get(urlPathEqualTo(APPS + "/aW5zdGFsbGF0aW9u/chat")).withHeader("Authorization", graph)
                .willReturn(okJson("{\"id\":\"" + CHAT + "\"}")));
        server.stubFor(post(urlPathMatching("/teams/v3/conversations/.*"))
                .withHeader("Authorization", equalTo("Bearer connector-token"))
                .willReturn(okJson("{\"id\":\"1700000000001\"}")));
    }

    private static void awaitDirectory(Users users, Map<String, String> resolver) throws Exception {
        var probe = new ResolveRequest(List.of("alice", "bob"), List.of(), null);
        for (long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos(); System.nanoTime() < deadline; ) {
            try {
                var loaded = users.resolve(probe, resolver).getBody();
                if (loaded != null && loaded.refused().isEmpty()) return;
            } catch (Exception notYet) {
                // The directory has not loaded yet.
            }
            Thread.sleep(250);
        }
        fail("The directory never loaded");
    }

    private static Map<String, String> bearer(Iam iam, String id, String secret, String scope) throws Exception {
        var reply = iam.call("default", "token", Iam.basic(id, secret),
                Map.of("grant_type", "client_credentials", "resource", USER, "scope", scope));
        assertEquals(200, reply.status(), id + " " + scope);
        return Map.of("Authorization", Iam.bearer(reply.body().get("access_token").stringValue()));
    }

    /**
     * The bundle as shipped with the standalone profile, plus the realm's Entra provider and grants, the Teams link
     * and message instances with their adapters, and the notification type. A Spring list is replaced whole, so the
     * realm's clients are the profile's own plus {@code user-identities}.
     */
    private ConfigurableApplicationContext bundle(int port, String microsoft) throws IOException {
        var ldif = Files.createDirectories(home.resolve("data/ldif/1")).resolve("chthonios.ldif");
        Files.writeString(ldif, LDIF);
        var settings = new LinkedHashMap<String, String>();
        var profile = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-standalone.properties"));
        int shipped = 0;
        for (String key : profile.stringPropertyNames()) {
            if (!key.startsWith(CLIENTS + "[")) continue;
            settings.put(key, profile.getProperty(key));
            shipped = Math.max(shipped, Integer.parseInt(key.substring(CLIENTS.length() + 1, key.indexOf(']'))) + 1);
        }
        String client = CLIENTS + "[" + shipped + "].";
        settings.put(client + "id", "user-identities");
        settings.put(client + "secret", PasswordHashes.hash("identities-only"));
        settings.put(client + "audiences", IAM);
        settings.put(client + "scopes", "iam:identities");

        String realm = "chthonios.service.iam.realms.default.";
        settings.put(realm + "grants[0].group", "DG-Super");
        settings.put(realm + "grants[0].audience", USER);
        settings.put(realm + "grants[0].scopes", "user:notify");
        settings.put(realm + "grants[1].group", "system:authenticated");
        settings.put(realm + "grants[1].audience", USER);
        settings.put(realm + "grants[1].scopes", "user:self");
        String entra = realm + "providers.entra.";
        settings.put(entra + "issuer-uri", ISSUER);
        settings.put(entra + "client-id", "iam");
        settings.put(entra + "groups-from", "ldap");
        settings.put(entra + "admission.allow-all", "true");
        settings.put(entra + "ldap.claim", "employee_number");
        settings.put(entra + "ldap.attribute", "employeeNumber");
        settings.put(entra + "ldap.link", "true");

        String link = "chthonios.service.user.links.teams.";
        settings.put("chthonios.service.user.realms.default.links", "teams");
        settings.put(link + "type", "teams");
        settings.put(link + "iam-provider", "entra");
        settings.put(link + "tenant-id", TENANT);
        settings.put(link + "graph-adapter", "teams-graph");
        settings.put(link + "message-provider", "teams");
        settings.put(link + "client-id", "user-identities");
        settings.put(link + "client-secret", "identities-only");

        String provider = "chthonios.service.message.transports.im.providers.teams.";
        settings.put(provider + "type", "teams");
        settings.put(provider + "adapter", "teams-connector");
        settings.put(provider + "graph-adapter", "teams-graph");
        settings.put(provider + "service-url", microsoft + "/teams/");
        settings.put(provider + "bot-id", BOT);
        settings.put(provider + "tenant-id", TENANT);
        settings.put(provider + "app-catalog-id", CATALOG);
        adapter(settings, "teams-connector", microsoft, "https://api.botframework.com/.default");
        adapter(settings, "teams-graph", microsoft, "https://graph.microsoft.com/.default");
        settings.put("chthonios.adapter.http.adapters.teams-graph.base-path", "/v1.0");

        String type = "chthonios.service.notify.realms.default.types[" + TYPE + "].";
        settings.put(type + "defaults.critical", "im");
        settings.put(type + "floors.critical", "im");

        var args = new ArrayList<>(List.of("--spring.profiles.active=standalone", "--server.address=127.0.0.1",
                "--server.port=" + port, "--management.server.port=0", "--chthonios.base-url=http://localhost:" + port,
                "--spring.ldap.embedded.port=" + TestSocketUtils.findAvailableTcpPort(), "--chthonios.home=" + home,
                "--chthonios.passphrase=test-only", "--camel.main.run-controller=false", "--logging.level.root=WARN"));
        settings.forEach((key, value) -> args.add("--" + key + "=" + value));
        return new SpringApplication(Application.class).run(args.toArray(String[]::new));
    }

    private static void adapter(Map<String, String> settings, String name, String origin, String scope) {
        String adapter = "chthonios.adapter.http.adapters." + name + ".";
        settings.put(adapter + "base-url", origin);
        settings.put(adapter + "authentication.type", "oauth2-client-credentials");
        settings.put(adapter + "authentication.token-url", origin + TOKEN);
        settings.put(adapter + "authentication.client-id", BOT);
        settings.put(adapter + "authentication.client-secret", "bot-only");
        settings.put(adapter + "authentication.scope", scope);
    }

    /** A throwaway certificate for the loopback address and for Entra's host name. */
    private Path certificate() throws Exception {
        var store = home.resolve("microsoft.p12");
        var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "local", "-keyalg", "RSA",
                "-dname", "CN=loopback", "-ext", "SAN=ip:127.0.0.1,dns:" + ENTRA_HOST, "-keystore", store.toString(),
                "-storetype", "PKCS12", "-storepass", "fixture").redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IOException("Could not create the loopback certificate");
        }
        return store;
    }

    /**
     * Brings the stand-in to this JVM's HTTP clients until closed. IAM treats a provider as Entra only by its real
     * issuer URL, so a CONNECT proxy on loopback carries requests for that one host to the stand-in, and none of them
     * leaves this machine. The stand-in's certificate is the only one trusted meanwhile.
     */
    private static final class Microsoft implements AutoCloseable {
        private final ServerSocket proxy = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final ProxySelector selector = ProxySelector.getDefault();
        private final SSLContext context = SSLContext.getDefault();
        private final String store = System.getProperty("javax.net.ssl.trustStore");
        private final String password = System.getProperty("javax.net.ssl.trustStorePassword");
        private final int target;

        Microsoft(Path trusted, int target) throws Exception {
            this.target = target;
            var keys = KeyStore.getInstance(trusted.toFile(), "fixture".toCharArray());
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(keys);
            var tls = SSLContext.getInstance("TLS");
            tls.init(null, trust.getTrustManagers(), null);
            // bus-http's clients read the properties; IAM's client takes the default context.
            System.setProperty("javax.net.ssl.trustStore", trusted.toString());
            System.setProperty("javax.net.ssl.trustStorePassword", "fixture");
            // Load the new store on this thread: a reload that races another client can hand it the old certificates.
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).init((KeyStore) null);
            SSLContext.setDefault(tls);
            var tunnel = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", proxy.getLocalPort()));
            ProxySelector.setDefault(new ProxySelector() {
                @Override public List<Proxy> select(URI uri) {
                    return List.of(ENTRA_HOST.equals(uri.getHost()) ? tunnel : Proxy.NO_PROXY);
                }

                @Override public void connectFailed(URI uri, SocketAddress address, IOException failure) {}
            });
            Thread.startVirtualThread(this::accept);
        }

        private void accept() {
            while (!proxy.isClosed()) {
                try {
                    var client = proxy.accept();
                    Thread.startVirtualThread(() -> tunnel(client));
                } catch (IOException closed) {
                    return;
                }
            }
        }

        private void tunnel(Socket client) {
            try (client; var server = new Socket("127.0.0.1", target)) {
                if (!head(client.getInputStream()).startsWith("CONNECT " + ENTRA_HOST + ":443 ")) return;
                client.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(UTF_8));
                var back = Thread.startVirtualThread(() -> copy(server, client));
                copy(client, server);
                back.join();
            } catch (IOException ended) {
                // The client sees the broken connection.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private static String head(InputStream in) throws IOException {
            var head = new StringBuilder();
            for (int next; head.indexOf("\r\n\r\n") < 0 && (next = in.read()) >= 0; ) head.append((char) next);
            return head.toString();
        }

        private static void copy(Socket from, Socket to) {
            try {
                from.getInputStream().transferTo(to.getOutputStream());
                to.shutdownOutput();
            } catch (IOException ended) {
                // Either side closed the connection.
            }
        }

        @Override public void close() throws IOException {
            proxy.close();
            ProxySelector.setDefault(selector);
            SSLContext.setDefault(context);
            restore("javax.net.ssl.trustStore", store);
            restore("javax.net.ssl.trustStorePassword", password);
        }

        private static void restore(String key, String value) {
            if (value == null) System.clearProperty(key);
            else System.setProperty(key, value);
        }
    }
}
