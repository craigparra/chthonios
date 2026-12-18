package org.chthonios.iam.realm.access;

import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.RealmsConfiguration;
import org.chthonios.iam.realm.user.DbSourceFactory;
import org.chthonios.iam.realm.user.IamTestDatabase;
import org.chthonios.iam.realm.user.UserSourceFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationCatalogTest {

    private static final String IAM = "chthonios.service.iam.";
    private static final String APPS = IAM + "applications.";
    private static final String AUDIENCE = "https://services.example.org/shared";
    private static final String SERVICE = "https://services.example.org/user";
    private static final HikariDataSource DATABASE = IamTestDatabase.migrated();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(RealmsConfiguration.class)
            .withBean("db", UserSourceFactory.class, () -> new DbSourceFactory(new JdbcTemplate(DATABASE)) {})
            .withPropertyValues("chthonios.base-url=https://platform.example.org",
                    IAM + "realms.default.sources=file");

    @AfterAll
    static void closeDatabase() {
        DATABASE.close();
    }

    @Test
    void refusesAnIamGrantOnIac() {
        String grant = IAM + "realms.default.grants[0]";
        runner.withPropertyValues("chthonios.service.iac.audience=" + AUDIENCE, grant + ".user=head",
                        grant + ".audience=" + AUDIENCE, grant + ".scopes=iam:admin")
                .run(context -> assertRefused(context.getStartupFailure(), IAM + "realms.default.grants"));
    }

    @Test
    void replicasShareOneRegistration() {
        runner.withPropertyValues(application("compute", "https://compute.example.org/iac", "iac-compute"))
                .withPropertyValues(application("context", "https://context.example.org/iac", "iac-context"))
                .run(context -> {
                    ApplicationCatalog catalog = context.getBean(ApplicationCatalog.class);
                    ApplicationCatalog sharedAudienceCatalog = catalog;
                    ApplicationCatalog.Application compute = catalog.require("default", "compute");
                    assertEquals("iac-browser-compute", catalog.require("default","compute").browserClient());
                    assertEquals("https://compute.example.org/iac/login/callback", compute.callback().toString());
                    assertEquals(1, sharedAudienceCatalog.iacAudiences().size());
                    assertEquals("https://context.example.org/iac/login/callback",
                            catalog.require("default", "context").callback().toString());
                    assertEquals("iac-compute", compute.machineClient());
                    assertThrows(UnsupportedOperationException.class, () -> compute.realms().clear());
                    assertThrows(UnsupportedOperationException.class, () -> catalog.iacAudiences().clear());
                });
    }

    @Test
    void implicitApplicationUsesConfiguredPathsWithoutRequiringAnIacClientRecord() {
        runner.withPropertyValues(IAM + "api.path=/signin", "chthonios.service.iac.api.path=resources",
                        "chthonios.service.iac.audience=https://resources.example.org",
                        IAM + "realms.partners.sources=file")
                .run(context -> {
                    ApplicationCatalog catalog = context.getBean(ApplicationCatalog.class);
                    for (String realm : Set.of("default", "partners")) {
                        ApplicationCatalog.Application app = catalog.require(realm, "iac");
                        assertEquals("iac-browser", app.browserClient());
                        assertEquals("chth-cli", catalog.cliClient(realm));
                        assertEquals("iac", app.machineClient());
                        assertEquals("https://platform.example.org/resources/login/callback", app.callback().toString());
                        assertEquals("https://platform.example.org/signin/realms/" + realm,
                                context.getBean(Realms.class).find(realm).orElseThrow().issuer());
                    }
                    assertEquals(Set.of("https://resources.example.org"), catalog.iacAudiences());
                });
    }

    @Test
    void explicitServiceRootsOverrideTheCommonBase() {
        runner.withPropertyValues(IAM + "base-url=https://id.example.org/iam",
                        "chthonios.service.iac.base-url=https://compute.example.org/api",
                        "chthonios.service.iac.client.id=custom-machine@local")
                .run(context -> {
                    assertEquals("https://id.example.org/iam/realms/default",
                            context.getBean(Realms.class).find("default").orElseThrow().issuer());
                    ApplicationCatalog.Application app = context.getBean(ApplicationCatalog.class).require("default", "iac");
                    assertEquals("https://compute.example.org/api/login/callback", app.callback().toString());
                    assertEquals("custom-machine@local", app.machineClient());
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"chthonios.base-url", IAM + "base-url"})
    void rejectsNonLoopbackHttpIssuersEvenWithAnHttpsIacRoot(String property) {
        runner.withPropertyValues(property + "=http://platform.example.org",
                        "chthonios.service.iac.base-url=https://compute.example.org/iac")
                .run(context -> assertRefused(context.getStartupFailure(), property));
    }

    @ParameterizedTest
    @ValueSource(strings = {"chthonios.base-url", IAM + "base-url"})
    void acceptsConfiguredLoopbackHttpIssuers(String property) {
        runner.withPropertyValues(property + "=http://[::1]:18123",
                        "chthonios.service.iac.base-url=https://compute.example.org/iac")
                .run(context -> assertEquals("http://[::1]:18123/realms/default",
                        context.getBean(Realms.class).find("default").orElseThrow().issuer()));
    }

    @Test
    void acceptsAnExplicitLoopbackDevelopmentRoot() {
        runner.withPropertyValues(application("compute", "http://localhost:18123/iac", "iac-compute"))
                .run(context -> assertEquals("http://localhost:18123/iac/login/callback",
                        context.getBean(ApplicationCatalog.class).require("default", "compute").callback().toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://compute.example.org/iac?return=secret",
            "https://compute.example.org/iac#secret",
            "https://secret@compute.example.org/iac",
            "http://compute.example.org/iac",
            "//compute.example.org/iac",
            "https://compute.example.org/internal/../iac"
    })
    void rejectsUnsafePublicRoots(String root) {
        runner.withPropertyValues(application("compute", root, "iac-compute"))
                .run(context -> assertRefused(context.getStartupFailure(), APPS + "compute.public-root"));
    }

    @Test
    void rejectsUnknownConfiguredRealms() {
        runner.withPropertyValues(application("compute", "https://compute.example.org/iac", "iac-compute"))
                .withPropertyValues(APPS + "compute.realms=missing")
                .run(context -> assertRefused(context.getStartupFailure(), APPS + "compute.realms"));
    }

    @Test
    void refusesUnregisteredApplicationsAndRealms() {
        runner.withPropertyValues(application("compute", "https://compute.example.org/iac", "iac-compute"))
                .withPropertyValues(IAM + "realms.partners.sources=file")
                .run(context -> {
                    ApplicationCatalog catalog = context.getBean(ApplicationCatalog.class);
                    assertThrows(IllegalArgumentException.class, () -> catalog.require("default", "other"));
                    assertThrows(IllegalArgumentException.class, () -> catalog.require("partners", "compute"));
                    assertThrows(IllegalArgumentException.class, () -> catalog.cliClient("missing"));
                });
    }

    @Test
    void rejectsCallbackCollisionsAfterNormalizingHostAndDefaultPort() {
        runner.withPropertyValues(application("compute", "https://compute.example.org/iac", "iac-compute"))
                .withPropertyValues(application("context", "https://COMPUTE.example.org:443/iac/", "iac-context"))
                .run(context -> assertRefused(context.getStartupFailure(), ".public-root"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"shared-machine", "iac-browser-compute", "chth-cli", ""})
    void rejectsMissingOrCollidingMachineClientMappings(String machine) {
        runner.withPropertyValues(application("compute", "https://compute.example.org/iac", "shared-machine"))
                .withPropertyValues(application("context", "https://context.example.org/iac", machine))
                .run(context -> assertRefused(context.getStartupFailure(), ".machine-client"));
    }

    @Test
    void disabledApplicationsDoNotRegisterBrowserClients() {
        runner.withPropertyValues(APPS + "compute.enabled=false")
                .run(context -> {
                    ApplicationCatalog catalog = context.getBean(ApplicationCatalog.class);
                    assertThrows(IllegalArgumentException.class, () -> catalog.require("default", "compute"));
                    assertTrue(catalog.iacAudiences().isEmpty());
                    assertEquals("chth-cli", catalog.cliClient("default"));
                });
    }

    @Test
    void scopesDefaultToIacAndADeclaredIacApplicationStillReplacesTheImplicitOne() {
        runner.withPropertyValues(application("compute", "https://compute.example.org/iac", "iac-compute"))
                .run(context -> {
                    ApplicationCatalog catalog = context.getBean(ApplicationCatalog.class);
                    assertEquals(Set.of("iac:read", "iac:write"), catalog.require("default", "compute").scopes());
                    assertThrows(IllegalArgumentException.class, () -> catalog.require("default", "iac"));
                    assertEquals(Set.of(AUDIENCE), catalog.iacAudiences());
                });
    }

    @Test
    void aServiceApplicationKeepsTheImplicitIacRegistration() {
        ApplicationCatalog.Application[] alone = new ApplicationCatalog.Application[1];
        runner.run(context -> alone[0] = context.getBean(ApplicationCatalog.class).require("default", "iac"));
        runner.withPropertyValues(service("user", "https://platform.example.org/user", "user-gateway", "user:self"))
                .run(context -> {
                    ApplicationCatalog catalog = context.getBean(ApplicationCatalog.class);
                    assertEquals(alone[0], catalog.require("default", "iac"));
                    ApplicationCatalog.Application user = catalog.require("default", "user");
                    assertEquals(Set.of("user:self"), user.scopes());
                    assertEquals("iac-browser-user", user.browserClient());
                    assertEquals(Set.of(alone[0].audience()), catalog.iacAudiences());
                    assertFalse(context.getBean(TargetPolicy.class).validGrant(SERVICE, Set.of("iac:read")));
                });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', emptyValue = "", value = {"user|openid", "user|iam:tokens", "user|user:self,iac:read",
            "user|iac:admin", "user|User:Self", "user|user", "user|user:self user:profile", "user|user:", "user|''",
            "iac|user:self"})
    void refusesBadScopes(String id, String scopes) {
        runner.withPropertyValues(service(id, "https://platform.example.org/" + id, id + "-gateway", scopes))
                .run(context -> assertRefused(context.getStartupFailure(), APPS + id + ".scopes"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://service-iac-v1.dev.chthonios.org", "https://service-iam-v1.dev.chthonios.org"})
    void refusesAServiceApplicationOnAReservedAudience(String audience) {
        runner.withPropertyValues(service("user", "https://platform.example.org/user", "user-gateway", "user:self"))
                .withPropertyValues(APPS + "user.audience=" + audience)
                .run(context -> assertRefused(context.getStartupFailure(), APPS + "user.audience"));
    }

    @Test
    void refusesApplicationsSharingAnAudienceWithDifferentScopes() {
        runner.withPropertyValues(service("user", "https://platform.example.org/user", "user-gateway", "user:self"))
                .withPropertyValues(service("people", "https://people.example.org/user", "people", "user:profile"))
                .run(context -> assertRefused(context.getStartupFailure(), APPS + "people.audience"));
    }

    private static String[] service(String id, String root, String machine, String scopes) {
        String prefix = APPS + id + ".";
        return new String[]{prefix + "public-root=" + root, prefix + "machine-client=" + machine,
                prefix + "audience=" + SERVICE, prefix + "realms=default", prefix + "scopes=" + scopes};
    }

    private static String[] application(String id, String root, String machine) {
        String prefix = APPS + id + ".";
        return new String[]{prefix + "public-root=" + root, prefix + "machine-client=" + machine,
                prefix + "audience=" + AUDIENCE, prefix + "realms=default"};
    }

    private static void assertRefused(Throwable failure, String property) {
        assertNotNull(failure);
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        assertTrue(failure.getMessage().contains(property), failure.getMessage());
        assertFalse(failure.getMessage().contains("secret"), failure.getMessage());
    }
}
