package org.chthonios.iam.realm;

import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.iam.realm.access.Grant;
import org.chthonios.iam.realm.user.DbSourceFactory;
import org.chthonios.iam.realm.user.IamTestDatabase;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.user.UserSource;
import org.chthonios.iam.realm.user.UserSourceFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealmPropertiesTest {

    private static final String P = "chthonios.service.iam.";
    private static final String HASH = PasswordEncoderFactories.createDelegatingPasswordEncoder().encode("pw");
    private static final String BASE = P + "base-url=http://localhost:8080/iam";

    private static final String REFRESH_LOGGER = "org.springframework.context.annotation.AnnotationConfigApplicationContext";
    private static final LoggingSystem LOGGING = LoggingSystem.get(RealmPropertiesTest.class.getClassLoader());

    private static final HikariDataSource DATABASE = IamTestDatabase.migrated();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(RealmsConfiguration.class)
            .withBean("db", UserSourceFactory.class, RealmPropertiesTest::databaseFactory)
            .withBean("ldap", UserSourceFactory.class, () -> emptySource("ldap"))
            .withPropertyValues(BASE);

    // A subclass, because the real factory waits for a migration bean that these small contexts do not have.
    private static UserSourceFactory databaseFactory() {
        return new DbSourceFactory(new JdbcTemplate(DATABASE)) {
        };
    }

    private static UserSourceFactory emptySource(String name) {
        return new UserSourceFactory() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public UserSource create(String realm) {
                return new UserSource() {
                    @Override
                    public String name() {
                        return name;
                    }

                    @Override
                    public Optional<RealmUser> find(String username) {
                        return Optional.empty();
                    }

                    @Override
                    public boolean passwordMatches(RealmUser user, String password) {
                        return false;
                    }

                    @Override
                    public Set<String> groups(RealmUser user) {
                        return Set.of();
                    }
                };
            }
        };
    }

    // Every refusal below makes Spring log the failed start-up; the assertions read it from the context instead.
    @BeforeAll
    static void quietenRefreshFailures() {
        LOGGING.setLogLevel(REFRESH_LOGGER, LogLevel.ERROR);
    }

    @AfterAll
    static void restoreRefreshLogging() {
        LOGGING.setLogLevel(REFRESH_LOGGER, null);
        DATABASE.close();
    }

    static Stream<Arguments> refusals() {
        String r = P + "realms.";
        String d = r + "default.";
        return Stream.of(
                refusal("plain text password", d + "users[0].password", d + "users[0].username=bob", d + "users[0].password=plain"),
                refusal("noop password", d + "users[0].password", d + "users[0].username=bob", d + "users[0].password={noop}plain"),
                refusal("plain text behind ldap", d + "users[0].password", d + "users[0].username=bob", d + "users[0].password={ldap}hunter2"),
                refusal("plain text behind bcrypt", d + "clients[0].secret", d + "clients[0].id=c", d + "clients[0].secret={bcrypt}hunter2"),
                refusal("unknown hash id", d + "users[0].password", d + "users[0].username=bob", d + "users[0].password={nope}abc"),
                refusal("plain text secret", d + "clients[0].secret", d + "clients[0].id=c", d + "clients[0].secret=plain"),
                refusal("noop secret", d + "clients[0].secret", d + "clients[0].id=c", d + "clients[0].secret={noop}plain"),
                refusal("unknown source", d + "sources", d + "sources=file,nope"),
                refusal("algorithm none", d + "algorithm", d + "algorithm=none"),
                refusal("algorithm HS256", d + "algorithm", d + "algorithm=HS256"),
                refusal("algorithm lowercase", d + "algorithm", d + "algorithm=rs256"),
                refusal("relative base-url", P + "base-url", P + "base-url=/iam"),
                refusal("trailing slash", P + "base-url", P + "base-url=http://localhost:8080/iam/"),
                refusal("query", P + "base-url", P + "base-url=http://localhost:8080/iam?x=1"),
                refusal("fragment", P + "base-url", P + "base-url=http://localhost:8080/iam#x"),
                refusal("duplicate username", d + "users[1].username",
                        d + "users[0].username=bob", d + "users[0].password=" + HASH,
                        d + "users[1].username=BOB", d + "users[1].password=" + HASH),
                refusal("colon in username", d + "users[0].username",
                        d + "users[0].username=a:b", d + "users[0].password=" + HASH),
                refusal("other letters in client id", d + "clients[0].id", d + "clients[0].id=jürgen", d + "clients[0].secret=" + HASH),
                refusal("colon in client id", d + "clients[0].id", d + "clients[0].id=a:b", d + "clients[0].secret=" + HASH),
                refusal("uppercase realm", r + "Partners", r + "Partners.sources=file"),
                refusal("underscore realm", r + "my_realm", r + "my_realm.sources=file"),
                refusal("grant with both", d + "grants[0]", d + "grants[0].user=bob", d + "grants[0].group=g",
                        d + "grants[0].audience=a", d + "grants[0].scopes=s"),
                refusal("grant with neither", d + "grants[0]", d + "grants[0].audience=a", d + "grants[0].scopes=s"));
    }

    private static Arguments refusal(String name, String property, String... values) {
        return Arguments.of(name, property, values);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusals")
    void startUpIsRefusedAndTheMessageNamesTheProperty(String name, String property, String[] values) {
        runner.withPropertyValues(values).run(context -> {
            assertNotNull(context.getStartupFailure(), name);
            String message = rootMessages(context.getStartupFailure());
            assertTrue(message.contains(property), message);
        });
    }

    @Test
    void aRefusalNamesTheUserButNeverThePassword() {
        runner.withPropertyValues(P + "realms.default.users[0].username=bob",
                        P + "realms.default.users[0].password=hunter2secret")
                .run(context -> {
                    String message = rootMessages(context.getStartupFailure());
                    assertTrue(message.contains("bob"), message);
                    assertFalse(message.contains("hunter2secret"), message);
                });
    }

    @Test
    void aMissingBaseUrlStopsStartUp() {
        new ApplicationContextRunner().withUserConfiguration(RealmsConfiguration.class).run(context -> {
            assertNotNull(context.getStartupFailure());
            assertTrue(rootMessages(context.getStartupFailure()).contains(P + "base-url"));
        });
    }

    @Test
    void aDefaultRealmExistsWithoutAnyConfigurationAndGetsTheShippedGrants() {
        runner.withPropertyValues(P + "audience=https://iam.test", "chthonios.service.iac.audience=https://iac.test",
                        "chthonios.service.user.audience=https://user.test")
                .run(context -> {
                    Realm realm = context.getBean(Realms.class).find("default").orElseThrow();
                    assertEquals("http://localhost:8080/iam/realms/default", realm.issuer());
                    assertEquals("RS256", realm.algorithm());
                    assertEquals(PasswordForToken.SERVICE_ACCOUNTS, realm.passwordForToken());
                    List<Grant> grants = realm.stores().getFirst().grants("anyone", Set.of("system:authenticated"));
                    assertEquals(3, grants.size());
                    assertTrue(grants.contains(new Grant(null, "system:authenticated", "https://iam.test", Set.of("iam:tokens"))));
                    assertTrue(grants.contains(new Grant(null, "system:authenticated", "https://iac.test",
                            Set.of("iac:read", "iac:write"))));
                    assertTrue(grants.contains(new Grant(null, "system:authenticated", "https://user.test",
                            Set.of("user:self"))));
                    assertTrue(realm.stores().getFirst().grants("anyone", Set.of()).isEmpty());
                });
    }

    @Test
    void theShippedGrantsApplyOnlyWhenDefaultHasNone() {
        runner.withPropertyValues(P + "realms.default.grants[0].group=ops",
                        P + "realms.default.grants[0].audience=https://x",
                        P + "realms.default.grants[0].scopes=x:y")
                .run(context -> {
                    Realm realm = context.getBean(Realms.class).find("default").orElseThrow();
                    assertTrue(realm.stores().getFirst().grants("anyone", Set.of("system:authenticated")).isEmpty());
                    assertEquals(1, realm.stores().getFirst().grants("anyone", Set.of("ops")).size());
                });
    }

    @Test
    void otherRealmsNeverGetTheShippedGrantsAndTakeTheirOwnSettings() {
        runner.withPropertyValues(P + "realms.partners.algorithm=ES384",
                        P + "realms.partners.password-for-token=nobody")
                .run(context -> {
                    Realms realms = context.getBean(Realms.class);
                    assertEquals(2, realms.all().size());
                    Realm partners = realms.find("partners").orElseThrow();
                    assertEquals("http://localhost:8080/iam/realms/partners", partners.issuer());
                    assertEquals("ES384", partners.algorithm());
                    assertEquals(PasswordForToken.NOBODY, partners.passwordForToken());
                    assertTrue(partners.stores().getFirst().grants("a", Set.of("system:authenticated")).isEmpty());
                    assertTrue(realms.find("missing").isEmpty());
                });
    }

    @Test
    void theInstanceWidePasswordForTokenIsTheDefaultForEveryRealm() {
        runner.withPropertyValues(P + "password-for-token=everyone").run(context ->
                assertEquals(PasswordForToken.EVERYONE,
                        context.getBean(Realms.class).find("default").orElseThrow().passwordForToken()));
    }

    @Test
    void aRealmThatOmitsSourcesUsesTheDefaultList() {
        assertEquals(List.of("file", "db", "ldap"), RealmProperties.DEFAULT_SOURCES);
        runner.withPropertyValues(P + "realms.default.users[0].username=Bob",
                        P + "realms.default.users[0].password=" + HASH)
                .run(context -> {
                    Realm realm = context.getBean(Realms.class).find("default").orElseThrow();
                    assertEquals("Bob", realm.users().find("bob").orElseThrow().username());
                });
    }

    @Test
    void theDatabaseStoreFollowsTheFileStoreInEveryRealmWhetherOrNotDbIsASource() {
        new JdbcTemplate(DATABASE).update(
                "insert into realm_group_members (realm, group_name, username_key) values ('default','dbgroup','zed')");
        runner.withPropertyValues(P + "realms.default.sources=file", P + "realms.partners.sources=file,db")
                .run(context -> {
                    Realms realms = context.getBean(Realms.class);
                    for (String name : List.of("default", "partners")) {
                        Realm realm = realms.find(name).orElseThrow();
                        assertEquals(2, realm.stores().size(), name);
                        assertEquals("FileSource", realm.stores().get(0).getClass().getSimpleName());
                        assertEquals("DbSource", realm.stores().get(1).getClass().getSimpleName());
                    }
                    assertEquals(Set.of("dbgroup"),
                            realms.find("default").orElseThrow().stores().get(1).groupsListing("ZED"));
                    assertTrue(realms.find("partners").orElseThrow().stores().get(1).groupsListing("zed").isEmpty());
                    assertTrue(realms.find("default").orElseThrow().users().find("zed").isEmpty());
                });
    }

    @Test
    void oneDatabaseSourceServesEachRealmInBothRoles() {
        AtomicInteger created = new AtomicInteger();
        DbSourceFactory real = new DbSourceFactory(new JdbcTemplate(DATABASE));
        UserSourceFactory counting = new UserSourceFactory() {
            @Override
            public String name() {
                return real.name();
            }

            @Override
            public UserSource create(String realm) {
                created.incrementAndGet();
                return real.create(realm);
            }
        };
        new ApplicationContextRunner().withUserConfiguration(RealmsConfiguration.class)
                .withBean("db", UserSourceFactory.class, () -> counting)
                .withBean("ldap", UserSourceFactory.class, () -> emptySource("ldap"))
                .withPropertyValues(BASE, P + "realms.partners.sources=file", P + "realms.other.sources=file,db")
                .run(context -> {
                    assertEquals(3, context.getBean(Realms.class).all().size());
                    assertEquals(3, created.get());
                });
    }

    @Test
    void aSourceNamedByAFactoryIsUsedInTheOrderGiven() {
        runner.withBean(UserSourceFactory.class, () -> new UserSourceFactory() {
                    @Override
                    public String name() {
                        return "extra";
                    }

                    @Override
                    public UserSource create(String realm) {
                        return new UserSource() {
                            @Override
                            public String name() {
                                return "extra";
                            }

                            @Override
                            public Optional<RealmUser> find(String username) {
                                return Optional.of(new RealmUser(username, "extra", false, null, null));
                            }

                            @Override
                            public boolean passwordMatches(RealmUser user, String password) {
                                return true;
                            }

                            @Override
                            public Set<String> groups(RealmUser user) {
                                return Set.of();
                            }
                        };
                    }
                })
                .withPropertyValues(P + "realms.default.sources=file,extra",
                        P + "realms.default.users[0].username=bob",
                        P + "realms.default.users[0].password=" + HASH)
                .run(context -> {
                    Realm realm = context.getBean(Realms.class).find("default").orElseThrow();
                    assertEquals("file", realm.users().find("bob").orElseThrow().source());
                    assertEquals("extra", realm.users().find("zed").orElseThrow().source());
                });
    }

    private static String rootMessages(Throwable t) {
        StringBuilder all = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            all.append(c.getMessage()).append('\n');
        }
        return all.toString();
    }
}
