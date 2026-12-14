package org.chthonios.iam.realm.user;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSearchEntry;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSearchRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSimpleBindRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryOperationInterceptor;
import com.unboundid.ldap.sdk.Attribute;
import com.unboundid.ldap.sdk.Entry;
import com.unboundid.ldap.sdk.Filter;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.ResultCode;
import com.unboundid.ldap.sdk.SearchRequest;
import com.unboundid.ldap.sdk.SearchResultReference;
import com.unboundid.ldap.sdk.schema.Schema;
import com.unboundid.ldif.LDIFException;
import org.chthonios.iam.realm.user.LdapSource.Settings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.ldap.PartialResultException;
import org.springframework.ldap.core.ContextSource;
import org.springframework.ldap.core.support.LdapContextSource;

import javax.naming.ldap.LdapName;
import javax.net.ServerSocketFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.chthonios.core.conf.Components.IAM_LDAP_CONTEXT_SOURCE_ALT;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LdapSourceTest {

    private static final String ROOT = "dc=example,dc=org";
    private static final String PEOPLE = "ou=people," + ROOT;
    private static final String ADMINS = "ou=admins," + ROOT;
    private static final String SERVICES = "ou=services," + ROOT;
    private static final String GROUPS = "ou=groups," + ROOT;
    private static final String SEARCHER = "cn=searcher";
    private static final String SEARCHER_PASSWORD = "searcherpass";
    private static final String DISABLED_RULE = "userAccountControl:1.2.840.113556.1.4.803:";

    private final Recorder recorder = new Recorder();
    private final Connections connections = new Connections();
    private InMemoryDirectoryServer server;

    @BeforeEach
    void startDirectory() throws Exception {
        startDirectory(Schema.getDefaultStandardSchema());
    }

    private void startDirectory(Schema schema) throws Exception {
        InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(ROOT);
        config.setSchema(schema);
        config.addAdditionalBindCredentials(SEARCHER, SEARCHER_PASSWORD);
        config.setMaxSizeLimit(1000);
        if (schema != null) {
            config.setEqualityIndexAttributes("member", "uid");
        }
        config.setListenerConfigs(new InMemoryListenerConfig("ldap", InetAddress.getLoopbackAddress(), 0, connections,
                null, null));
        config.addInMemoryOperationInterceptor(recorder);
        server = new InMemoryDirectoryServer(config);
        server.add("dn: " + ROOT, "objectClass: domain", "dc: example");
        for (String unit : List.of("people", "admins", "services", "groups")) {
            server.add("dn: ou=" + unit + "," + ROOT, "objectClass: organizationalUnit", "ou: " + unit);
        }
        server.startListening();
    }

    @AfterEach
    void stopDirectory() {
        server.shutDown(true);
    }

    @Test
    void findsAUserInAnyBaseAndUsesTheDirectorysSpelling() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass", "displayName: Bob H", "mail: bob@example.org");
        person("uid=Ann," + ADMINS, "Ann", "annpass");

        RealmUser bob = source().find("BOB").orElseThrow();
        assertEquals(new RealmUser("bob", "ldap", false, "Bob H", "bob@example.org"), bob);
        RealmUser ann = source().find("ann").orElseThrow();
        assertEquals(new RealmUser("Ann", "ldap", false, "cn of Ann", null), ann);
        assertTrue(source().passwordMatches(ann, "annpass"));
        assertTrue(source().find("nobody").isEmpty());
        assertTrue(source().find(null).isEmpty());
        assertTrue(source().find(" ").isEmpty());
    }

    @Test
    void matchesBinaryActiveDirectorySid() throws Exception {
        stopDirectory();
        var schema = Schema.getDefaultStandardSchema().getSchemaEntry().duplicate();
        schema.addAttribute("attributeTypes", "( 1.2.840.113556.1.4.146 NAME 'objectSid' EQUALITY octetStringMatch "
                + "SYNTAX 1.3.6.1.4.1.1466.115.121.1.40 SINGLE-VALUE )");
        startDirectory(new Schema(schema));
        var person = new Entry("uid=bob," + PEOPLE);
        person.addAttribute("objectClass", "inetOrgPerson", "extensibleObject");
        person.addAttribute("cn", "Bob");
        person.addAttribute("sn", "Example");
        person.addAttribute("uid", "bob");
        person.addAttribute("objectSid", new byte[] {1, 5, 0, 0, 0, 0, 0, 5, 21, 0, 0, 0,
                1, 0, 0, 0, 2, 0, 0, 0, 3, 0, 0, 0, (byte) 0xe8, 3, 0, 0});
        server.add(person);
        assertEquals("bob", source().match("objectSid", "S-1-5-21-1-2-3-1000").user().username());
        for (String invalid : List.of("S-1-5-21-1-2-3-1001", "S-1-5-21-1-2-3-4294968296", "S-1-5-*)",
                "S-1-281474976710661-21-1-2-3-1000")) {
            assertThrows(ProviderAdmission.Denied.class, () -> source().match("objectSid", invalid), invalid);
        }
    }

    @Test
    void marksOnlyTheServiceAccountBase() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "pw");
        person("uid=ann," + ADMINS, "ann", "pw");
        person("uid=svc," + SERVICES, "svc", "pw");

        assertFalse(source().find("bob").orElseThrow().serviceAccount());
        assertFalse(source().find("ann").orElseThrow().serviceAccount());
        assertTrue(source().find("svc").orElseThrow().serviceAccount());
    }

    @Test
    void nobodyIsAServiceAccountWhenTheBasesAreTheSame() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "pw");

        LdapSource source = source(settings(List.of(PEOPLE), "OU=People, DC=example,DC=org", false));
        assertFalse(source.find("bob").orElseThrow().serviceAccount());
    }

    @Test
    void aPersonInABaseInsideTheServiceAccountBaseIsNotAServiceAccount() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "pw");
        person("uid=svc," + SERVICES, "svc", "pw");

        LdapSource source = source(settings(List.of("OU=People, DC=example, DC=org"), ROOT, false));
        assertFalse(source.find("bob").orElseThrow().serviceAccount());
        assertTrue(source.find("svc").orElseThrow().serviceAccount());
    }

    @Test
    void anEntryInAServiceAccountBaseInsideAPeopleBaseIsAServiceAccount() throws Exception {
        String services = "ou=svc," + PEOPLE;
        server.add("dn: " + services, "objectClass: organizationalUnit", "ou: svc");
        person("uid=bob," + PEOPLE, "bob", "pw");
        person("uid=robot," + services, "robot", "pw");

        LdapSource source = source(settings(List.of(PEOPLE), services, false));
        assertFalse(source.find("bob").orElseThrow().serviceAccount());
        assertTrue(source.find("robot").orElseThrow().serviceAccount());
    }

    @Test
    void theClosestBaseDecidesWhateverTheOrderOfTheBases() throws Exception {
        String inner = "ou=inner," + SERVICES;
        server.add("dn: " + inner, "objectClass: organizationalUnit", "ou: inner");
        person("uid=ann," + inner, "ann", "pw");
        person("uid=svc," + SERVICES, "svc", "pw");
        person("uid=bob," + PEOPLE, "bob", "pw");

        for (List<String> userBases : List.of(List.of(ROOT, inner), List.of(inner, ROOT))) {
            LdapSource source = source(settings(userBases, SERVICES, false));
            assertFalse(source.find("ann").orElseThrow().serviceAccount());
            assertTrue(source.find("svc").orElseThrow().serviceAccount());
            assertFalse(source.find("bob").orElseThrow().serviceAccount());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void nobodyIsAServiceAccountWhenThatBaseIsBlank(String base) throws Exception {
        person("uid=bob," + PEOPLE, "bob", "pw");

        assertFalse(source(settings(List.of(PEOPLE), base, false)).find("bob").orElseThrow().serviceAccount());
    }

    @Test
    void refusesAUsernameInTwoBases() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "peoplepass");
        person("uid=bob," + ADMINS, "Bob", "adminpass");

        List<ILoggingEvent> logged = logged(() -> {
            assertThrows(DuplicateUserException.class, () -> source().find("bob"));
            assertFalse(source().passwordMatches(user("bob"), "peoplepass"));
        });
        assertEquals(2, logged.size());
        for (ILoggingEvent event : logged) {
            assertEquals(Level.WARN, event.getLevel());
            assertTrue(event.getFormattedMessage().contains("'bob'"));
            assertFalse(event.getFormattedMessage().contains("peoplepass"));
        }
        assertEquals(Set.of(SEARCHER), Set.copyOf(recorder.binds));
    }

    @Test
    void theSameEntryInOverlappingBasesIsOneMatch() throws Exception {
        person("uid=svc," + SERVICES, "svc", "svcpass");

        LdapSource source = source(settings(List.of(ROOT, "DC=Example, DC=org", SERVICES.toUpperCase(), SERVICES),
                null, false));
        RealmUser svc = source.find("svc").orElseThrow();
        assertFalse(svc.serviceAccount());
        assertTrue(source.passwordMatches(svc, "svcpass"));

        assertTrue(source(settings(List.of(ROOT), SERVICES, false)).find("svc").orElseThrow().serviceAccount());
    }

    @Test
    void theSameEntryIsOneMatchHoweverTheDirectoryWritesItsName() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "pw");
        recorder.respell = true;

        assertTrue(source(settings(List.of(ROOT, PEOPLE), null, false)).find("bob").isPresent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "bo*", "bob)(uid=*", "\\2a"})
    void aUsernameIsNeverAPattern(String username) throws Exception {
        person("uid=bob," + PEOPLE, "bob", "pw");

        assertTrue(source().find(username).isEmpty());
    }

    @Test
    void returnsTheValueThatWasAskedForWhenTheFieldHasSeveral() throws Exception {
        person("uid=robert," + PEOPLE, "robert", "pw", "uid: Bob");

        assertEquals("Bob", source().find("bob").orElseThrow().username());
        assertEquals("robert", source().find("ROBERT").orElseThrow().username());
    }

    @Test
    void aLooserMatchByTheDirectoryIsNotTheUser() throws Exception {
        person("uid=space cadet," + PEOPLE, "space cadet", "pw");

        assertTrue(source().find("space cadet").isPresent());
        assertTrue(source().find("space  cadet").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void refusesABlankPassword(String password) throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        RealmUser bob = source().find("bob").orElseThrow();
        recorder.binds.clear();

        assertFalse(source().passwordMatches(bob, password));
        assertFalse(source().passwordMatches(bob, null));
        assertEquals(List.of(), recorder.binds);
    }

    @Test
    void aWrongPasswordIsFalseAndAStoppedServerIsUnavailable() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        LdapSource source = source();
        RealmUser bob = source.find("bob").orElseThrow();
        assertTrue(source.passwordMatches(bob, "bobpass"));
        assertFalse(source.passwordMatches(bob, "wrong"));
        assertFalse(source.passwordMatches(user("nobody"), "bobpass"));

        server.shutDown(true);
        assertThrows(SourceUnavailableException.class, () -> source.find("bob"));
        assertThrows(SourceUnavailableException.class, () -> source.passwordMatches(bob, "bobpass"));
        assertThrows(SourceUnavailableException.class, () -> source.groups(bob));
    }

    @Test
    void aRefusalOfTheSearchAccountIsUnavailable() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        LdapContextSource refused = context();
        refused.setPassword("stale");
        LdapSource source = new LdapSource(refused, settings(List.of(PEOPLE), SERVICES, false));

        assertThrows(SourceUnavailableException.class, () -> source.find("bob"));
        assertThrows(SourceUnavailableException.class, () -> source.passwordMatches(user("bob"), "bobpass"));
        assertThrows(SourceUnavailableException.class, () -> source.groups(user("bob")));
    }

    @ParameterizedTest
    @CsvSource({"INVALID_CREDENTIALS,false", "INAPPROPRIATE_AUTHENTICATION,false", "UNWILLING_TO_PERFORM,false",
            "CONSTRAINT_VIOLATION,false", "NO_SUCH_OBJECT,false", "INSUFFICIENT_ACCESS_RIGHTS,false",
            "BUSY,true", "UNAVAILABLE,true", "OPERATIONS_ERROR,true"})
    void onlyARefusalOfTheUsersOwnBindIsAWrongPassword(String code, boolean unavailable) throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        recorder.userBindResult = (ResultCode) ResultCode.class.getField(code).get(null);

        if (unavailable) {
            assertThrows(SourceUnavailableException.class, () -> source().passwordMatches(user("bob"), "bobpass"));
        } else {
            assertFalse(source().passwordMatches(user("bob"), "bobpass"));
        }
    }

    @ParameterizedTest
    @CsvSource({"typo,services,groups,user.searchbase,MISSING",
            "people,typo,groups,user.searchbase.service.accounts,MISSING",
            "people,services,typo,group.searchbase,MISSING",
            "typo,services,groups,user.searchbase,FOREIGN",
            "people,typo,groups,user.searchbase.service.accounts,FOREIGN",
            "people,services,typo,group.searchbase,FOREIGN",
            "typo,services,groups,user.searchbase,FOREIGN_WITH_REFERENCES",
            "people,typo,groups,user.searchbase.service.accounts,FOREIGN_WITH_REFERENCES",
            "people,services,typo,group.searchbase,FOREIGN_WITH_REFERENCES"})
    void aMissingBaseIsUnavailableAndTheErrorSaysWhatToFix(String people, String services, String groups,
                                                           String property, String answer) throws Exception {
        // Active Directory answers a base outside its own domains with a referral, not with "no such object".
        recorder.foreignBase = answer.equals("MISSING") ? null : "ou=typo," + ROOT;
        recorder.referrals = answer.equals("FOREIGN_WITH_REFERENCES");
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        LdapSource source = source(new Settings(List.of("ou=" + people + "," + ROOT), "ou=" + services + "," + ROOT,
                "uid", "ou=" + groups + "," + ROOT, "member", false));

        List<ILoggingEvent> logged = logged(() -> {
            String message = assertThrows(SourceUnavailableException.class, () -> source.groups(user("bob")))
                    .getMessage();
            assertTrue(message.contains("'ou=typo," + ROOT + "'"), message);
            assertTrue(message.matches(".*chthonios\\.adapter\\.ldap\\." + property.replace(".", "\\.") + "\\b.*"),
                    message);
        });
        assertEquals(1, logged.size());
        assertEquals(Level.ERROR, logged.getFirst().getLevel());
        assertTrue(logged.getFirst().getFormattedMessage().contains("'ou=typo," + ROOT + "'"));
        assertTrue(logged.getFirst().getFormattedMessage().contains("chthonios.adapter.ldap." + property));
    }

    @Test
    void aMissingBaseIsLoggedOnceUntilItIsFoundAgain() throws Exception {
        String base = "ou=late," + ROOT;
        LdapSource source = source(settings(List.of(base), null, false));
        Runnable threeLookups = () -> {
            for (int i = 0; i < 3; i++) {
                assertTrue(assertThrows(SourceUnavailableException.class, () -> source.find("bob")).getMessage()
                        .contains("'" + base + "'"));
            }
        };
        assertEquals(1, logged(threeLookups).size());

        server.add("dn: " + base, "objectClass: organizationalUnit", "ou: late");
        recorder.referrals = true;
        assertEquals(0, logged(() -> assertTrue(source.find("bob").isEmpty())).size());

        server.delete(base);
        assertEquals(1, logged(threeLookups).size());
    }

    @Test
    void namesWithCommasQuotesSlashesAndAccentsWorkThroughout() throws Exception {
        Entry smith = new Entry("cn=Smith\\, \\\"Zoë\\\" a/b," + PEOPLE, new Attribute("objectClass", "inetOrgPerson"),
                new Attribute("uid", "zoë"), new Attribute("cn", "Smith, \"Zoë\" a/b"), new Attribute("sn", "Smith"),
                new Attribute("userPassword", "zoëpass"));
        server.add(smith);
        server.add(groupEntry("cn=Ops\\, \\\"Éire\\\" n/s (all)*," + GROUPS, "Ops, \"Éire\" n/s (all)*", smith.getDN()));
        group("outer", "cn=Ops\\, \\\"Éire\\\" n/s (all)*," + GROUPS);

        LdapSource source = source();
        RealmUser zoe = source.find("ZOË").orElseThrow();
        assertEquals("zoë", zoe.username());
        assertTrue(source.passwordMatches(zoe, "zoëpass"));
        assertFalse(source.passwordMatches(zoe, "zoepass"));
        assertEquals(Set.of("Ops, \"Éire\" n/s (all)*", "outer"), source.groups(zoe));
    }

    @Test
    void followsNestedGroupsAndSurvivesACycle() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "pw");
        group("a", "uid=bob," + PEOPLE, "cn=c," + GROUPS);
        group("b", "cn=a," + GROUPS);
        group("c", "cn=b," + GROUPS);
        group("other", "uid=ann," + PEOPLE);
        recorder.respell = true;

        assertEquals(Set.of("a", "b", "c"), source().groups(user("bob")));
        List<LdapName> asked = recorder.membersAskedAbout();
        assertEquals(4, asked.size(), "the user and each group are asked about once");
        assertEquals(4, new HashSet<>(asked).size());
        assertTrue(source().groups(user("nobody")).isEmpty());
    }

    @Test
    void returnsAllOfSeveralThousandGroups() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "pw");
        Set<String> expected = new TreeSet<>();
        for (int i = 0; i < 3000; i++) {
            group("g" + i, "uid=bob," + PEOPLE);
            expected.add("g" + i);
        }
        group("nested", "cn=g2999," + GROUPS);
        expected.add("nested");
        recorder.searches.clear();
        recorder.searchConnections.clear();

        assertEquals(expected, new TreeSet<>(source().groups(user("bob"))));
        assertTrue(recorder.searches.size() < 60, recorder.searches.size() + " searches");
        assertTrue(recorder.searches.stream().allMatch(f -> f.toString().length() < 20_000));
        assertTrue(recorder.searchConnections.size() <= 2, "pages share a connection");
        connections.awaitAllClosed();
    }

    @Test
    void readsEveryPageWhenTheDirectoryAlsoReturnsReferrals() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        for (int i = 0; i < 1100; i++) {
            group("g" + i, "uid=bob," + PEOPLE);
        }
        recorder.referrals = true;

        assertTrue(source().passwordMatches(source().find("bob").orElseThrow(), "bobpass"));
        assertEquals(1100, source().groups(user("bob")).size());
        connections.awaitAllClosed();
    }

    @Test
    void aPartialAnswerForAnyOtherReasonThanReferencesIsUnavailable() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        LdapSource source = source();
        recorder.partialResults = true;
        for (String name : List.of("bob", "nobody")) {
            SourceUnavailableException thrown =
                    assertThrows(SourceUnavailableException.class, () -> source.find(name));
            assertInstanceOf(PartialResultException.class, thrown.getCause());
            assertFalse(thrown.getMessage().contains("chthonios.adapter.ldap"), thrown.getMessage());
        }
        assertThrows(SourceUnavailableException.class, () -> source.groups(user("bob")));
        connections.awaitAllClosed();
    }

    @Test
    void neverReturnsOnlyPartOfTheGroups() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        for (int i = 0; i < 600; i++) {
            group("g" + i, "uid=bob," + PEOPLE);
        }
        recorder.failGroupSearch = 2;
        assertThrows(SourceUnavailableException.class, () -> source().groups(user("bob")));

        recorder.failGroupSearch = 1;
        assertThrows(SourceUnavailableException.class, () -> source().groups(user("bob")));
        connections.awaitAllClosed();
    }

    @Test
    void closesItsConnectionsWhateverTheAnswer() throws Exception {
        person("uid=bob," + PEOPLE, "bob", "bobpass");
        source().find("bob");
        source().find("nobody");
        source().passwordMatches(user("bob"), "bobpass");
        source().passwordMatches(user("bob"), "wrong");

        connections.awaitAllClosed();
    }

    @Test
    void searchesBelowTheBaseOfTheContext() throws Exception {
        person("uid=svc," + SERVICES, "svc", "svcpass");
        group("a", "uid=svc," + SERVICES);
        group("b", "cn=a," + GROUPS);
        LdapContextSource context = context();
        context.setBase(ROOT);
        context.afterPropertiesSet();

        LdapSource source = new LdapSource(context,
                new Settings(List.of("ou=people"), "ou=services", "uid", "ou=groups", "member", false));
        RealmUser svc = source.find("svc").orElseThrow();
        assertTrue(svc.serviceAccount());
        assertTrue(source.passwordMatches(svc, "svcpass"));
        assertEquals(Set.of("a", "b"), source.groups(svc));
    }

    @Test
    void buildsTheActiveDirectorySearches() throws Exception {
        server.shutDown(true);
        startDirectory(null);
        recorder.activeDirectory = true;
        person("cn=Smith\\, Bob (x)," + PEOPLE, "bob", "bobpass", "objectClass: user", "objectCategory: person");
        server.add(groupEntry("cn=a," + GROUPS, "a", "cn=Smith\\, Bob (x)," + PEOPLE));
        LdapSource source = source(settings(List.of(PEOPLE), null, true));

        RealmUser bob = source.find("b*b").orElse(null);
        assertNull(bob);
        assertEquals(List.of("(&(uid=b\\2ab)(objectCategory=person)(objectClass=user)(!(" + DISABLED_RULE + "=2)))"),
                recorder.texts());

        recorder.searches.clear();
        assertTrue(source.passwordMatches(user("bob"), "bobpass"));
        assertEquals(List.of("(&(uid=bob)(objectCategory=person)(objectClass=user)(!(" + DISABLED_RULE + "=2)))"),
                recorder.texts());

        recorder.searches.clear();
        assertEquals(Set.of("a"), source.groups(user("bob")));
        assertEquals(2, recorder.searches.size(), "the server follows the nesting, so one search is enough");
        assertEquals("(member:1.2.840.113556.1.4.1941:=cn=Smith\\5c, Bob \\28x\\29," + PEOPLE + ")",
                recorder.texts().getLast());
    }

    /** The attributes are those Active Directory gives each kind of entry. Its schema is not in the test server. */
    @ParameterizedTest
    @CsvSource({"person,user,true", "computer,user computer,false",
            "msDS-Group-Managed-Service-Account,user computer msDS-GroupManagedServiceAccount,false",
            "person,contact,false"})
    void onlyPeopleInActiveDirectoryAreUsers(String category, String classes, boolean user) throws Exception {
        server.shutDown(true);
        startDirectory(null);
        server.add(new Entry("cn=pc1," + PEOPLE, new Attribute("objectClass", classes.split(" ")),
                new Attribute("objectCategory", category), new Attribute("uid", "pc1"),
                new Attribute("userPassword", "pw")));
        assertTrue(source().find("pc1").isPresent(), "another directory has no such rule");

        recorder.activeDirectory = true;
        LdapSource source = source(settings(List.of(PEOPLE), null, true));
        assertEquals(user, source.find("pc1").isPresent());
        assertEquals(user, source.passwordMatches(user("pc1"), "pw"));
    }

    @Test
    void configuresActiveDirectoryFromTheProfileUnlessAPropertySaysOtherwise() throws Exception {
        server.shutDown(true);
        startDirectory(null);
        person("uid=bob," + PEOPLE, "bob", "bobpass", "objectClass: user", "objectCategory: person");
        recorder.activeDirectory = true;

        assertTrue(asksAsActiveDirectory(runner()));
        assertFalse(asksAsActiveDirectory(runner().withPropertyValues("spring.profiles.active=in-memory")));
        assertFalse(asksAsActiveDirectory(
                runner().withPropertyValues("chthonios.adapter.ldap.active-directory=false")));
        assertTrue(asksAsActiveDirectory(runner().withPropertyValues("spring.profiles.active=standalone",
                "chthonios.adapter.ldap.active-directory=true")));
    }

    @Test
    void leavesTheSharedContextSourceAsTheOnlyOneOthersCanInject() {
        runner().run(context -> {
            assertNull(context.getStartupFailure());
            assertArrayEquals(new String[]{IAM_LDAP_CONTEXT_SOURCE_ALT},
                    context.getBeanNamesForType(ContextSource.class));
            assertEquals("ldap", context.getBean(UserSourceFactory.class).name());
        });
    }

    @Test
    void givesUpOnADirectoryThatDoesNotAnswer() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            runner().withPropertyValues("chthonios.adapter.ldap.urls=ldap://localhost:" + silent.getLocalPort())
                    .run(context -> {
                        UserSource source = context.getBean(UserSourceFactory.class).create("default");
                        assertTimeoutPreemptively(Duration.ofSeconds(9),
                                () -> assertThrows(SourceUnavailableException.class, () -> source.find("bob")));
                    });
        }
    }

    private boolean asksAsActiveDirectory(ApplicationContextRunner runner) {
        recorder.searches.clear();
        runner.run(context -> assertEquals("bob", context.getBean(UserSourceFactory.class).create("default")
                .find("BOB").orElseThrow().username()));
        assertNotEquals(0, recorder.searches.size());
        return recorder.texts().stream().allMatch(f -> f.contains(DISABLED_RULE));
    }

    private ApplicationContextRunner runner() {
        String p = "chthonios.adapter.ldap.";
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
                .withUserConfiguration(LdapSourceConf.class)
                .withInitializer(context -> {
                    String profile = context.getEnvironment().getProperty("spring.profiles.active");
                    if (profile != null) {
                        context.getEnvironment().setActiveProfiles(profile);
                    }
                })
                .withPropertyValues(p + "urls=ldap://localhost:" + server.getListenPort(), p + "username=" + SEARCHER,
                        p + "password=" + SEARCHER_PASSWORD, p + "user.searchbase=" + PEOPLE,
                        p + "user.searchbase.privileged=" + ADMINS, p + "user.searchbase.service.accounts=" + SERVICES,
                        p + "group.searchbase=" + GROUPS, p + "group.searchfield=member");
    }

    private LdapSource source() {
        return source(settings(List.of(PEOPLE, ADMINS), SERVICES, false));
    }

    private LdapSource source(Settings settings) {
        return new LdapSource(context(), settings);
    }

    private static Settings settings(List<String> userBases, String serviceAccountBase, boolean activeDirectory) {
        return new Settings(userBases, serviceAccountBase, "uid", GROUPS, "member", activeDirectory);
    }

    private LdapContextSource context() {
        LdapContextSource context = new LdapContextSource();
        context.setUrl("ldap://localhost:" + server.getListenPort());
        context.setUserDn(SEARCHER);
        context.setPassword(SEARCHER_PASSWORD);
        context.afterPropertiesSet();
        return context;
    }

    private static List<ILoggingEvent> logged(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(LdapSource.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setAdditive(false);
        try {
            action.run();
        } finally {
            logger.setAdditive(true);
            logger.detachAppender(appender);
        }
        return appender.list;
    }

    private static RealmUser user(String username) {
        return new RealmUser(username, "ldap", false, null, null);
    }

    private void person(String dn, String uid, String password, String... more) throws LDAPException {
        List<String> lines = new ArrayList<>(List.of("dn: " + dn, "objectClass: inetOrgPerson", "cn: cn of " + uid,
                "sn: " + uid, "uid: " + uid, "userPassword: " + password));
        lines.addAll(List.of(more));
        Entry entry;
        try {
            entry = new Entry(lines.toArray(String[]::new));
        } catch (LDIFException e) {
            throw new IllegalArgumentException(e);
        }
        if (entry.getRDN().hasAttribute("cn")) {
            entry.addAttribute("cn", entry.getRDN().getAttributeValues()[0]);
        }
        server.add(entry);
    }

    private void group(String cn, String... members) throws LDAPException {
        server.add(groupEntry("cn=" + cn + "," + GROUPS, cn, members));
    }

    private static Entry groupEntry(String dn, String cn, String... members) throws LDAPException {
        return new Entry(dn, new Attribute("objectClass", "groupOfNames"), new Attribute("cn", cn),
                new Attribute("member", members));
    }

    /** Records what reaches the server, and makes it behave like the other directories IAM meets. */
    private static final class Recorder extends InMemoryOperationInterceptor {

        private final List<String> binds = new CopyOnWriteArrayList<>();
        private final List<Filter> searches = new CopyOnWriteArrayList<>();
        private final Set<Long> searchConnections = ConcurrentHashMap.newKeySet();
        private volatile ResultCode userBindResult;
        private volatile boolean respell;
        private volatile boolean referrals;
        private volatile boolean partialResults;
        private volatile String foreignBase;
        private volatile boolean activeDirectory;
        private volatile int failGroupSearch;
        private int entries;

        @Override
        public void processSimpleBindRequest(InMemoryInterceptedSimpleBindRequest request) throws LDAPException {
            String dn = request.getRequest().getBindDN();
            binds.add(dn);
            if (userBindResult != null && !dn.equals(SEARCHER)) {
                throw new LDAPException(userBindResult);
            }
        }

        @Override
        public void processSearchRequest(InMemoryInterceptedSearchRequest request) throws LDAPException {
            Filter filter = request.getRequest().getFilter();
            searches.add(filter);
            searchConnections.add(request.getConnectionID());
            if (filter.toString().contains("member") && failGroupSearch > 0 && --failGroupSearch == 0) {
                throw new LDAPException(ResultCode.SIZE_LIMIT_EXCEEDED);
            }
            if (referrals) {
                request.sendSearchReference(new SearchResultReference(
                        new String[]{"ldap://elsewhere.invalid/DC=elsewhere"}, null));
            }
            if (partialResults) {
                throw new LDAPException(ResultCode.valueOf(9), "partial results");
            }
            if (request.getRequest().getBaseDN().equals(foreignBase)) {
                throw new LDAPException(ResultCode.REFERRAL, "0000202B: RefErr: DSID-03100835, data 0, 1 access points",
                        null, new String[]{"ldap://elsewhere.invalid/" + foreignBase});
            }
            if (activeDirectory) {
                SearchRequest plain = request.getRequest().duplicate();
                plain.setFilter(withoutActiveDirectoryRules(filter));
                request.setRequest(plain);
            }
        }

        @Override
        public void processSearchEntry(InMemoryInterceptedSearchEntry result) {
            if (respell && entries++ % 2 == 1) {
                Entry entry = result.getSearchEntry().duplicate();
                entry.setDN(entry.getDN().toUpperCase().replace(",", " , "));
                result.setSearchEntry(entry);
            }
        }

        private static Filter withoutActiveDirectoryRules(Filter filter) {
            if (filter.getFilterType() == Filter.FILTER_TYPE_AND) {
                return Filter.createANDFilter(Stream.of(filter.getComponents())
                        .filter(part -> part.getFilterType() != Filter.FILTER_TYPE_NOT).toList());
            }
            return filter.getFilterType() == Filter.FILTER_TYPE_EXTENSIBLE_MATCH
                    ? Filter.createEqualityFilter(filter.getAttributeName(), filter.getAssertionValue()) : filter;
        }

        private List<String> texts() {
            return searches.stream().map(Filter::toString).toList();
        }

        private List<LdapName> membersAskedAbout() throws Exception {
            List<LdapName> names = new ArrayList<>();
            for (Filter filter : searches) {
                for (Filter part : filter.getFilterType() == Filter.FILTER_TYPE_OR ? filter.getComponents()
                        : new Filter[]{filter}) {
                    if ("member".equals(part.getAttributeName())) {
                        names.add(new LdapName(part.getAssertionValue()));
                    }
                }
            }
            return names;
        }
    }

    /** Keeps the server's end of every connection, which the server closes once the client has closed its own. */
    private static final class Connections extends ServerSocketFactory {

        private final List<Socket> accepted = new CopyOnWriteArrayList<>();

        @Override
        public ServerSocket createServerSocket() throws IOException {
            return new ServerSocket() {
                @Override
                public Socket accept() throws IOException {
                    Socket socket = super.accept();
                    accepted.add(socket);
                    return socket;
                }
            };
        }

        @Override
        public ServerSocket createServerSocket(int port) throws IOException {
            return createServerSocket(port, 50, null);
        }

        @Override
        public ServerSocket createServerSocket(int port, int backlog) throws IOException {
            return createServerSocket(port, backlog, null);
        }

        @Override
        public ServerSocket createServerSocket(int port, int backlog, InetAddress address) throws IOException {
            ServerSocket socket = createServerSocket();
            socket.bind(new InetSocketAddress(address, port), backlog);
            return socket;
        }

        private void awaitAllClosed() throws InterruptedException {
            assertFalse(accepted.isEmpty());
            for (int i = 0; i < 100 && !accepted.stream().allMatch(Socket::isClosed); i++) {
                Thread.sleep(50);
            }
            assertTrue(accepted.stream().allMatch(Socket::isClosed), "every connection is closed");
        }
    }
}
