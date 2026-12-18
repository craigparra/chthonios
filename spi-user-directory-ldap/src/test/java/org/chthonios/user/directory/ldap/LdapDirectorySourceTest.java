package org.chthonios.user.directory.ldap;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSearchRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryOperationInterceptor;
import com.unboundid.ldap.sdk.Entry;
import com.unboundid.ldap.sdk.Filter;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.ReadOnlySearchRequest;
import com.unboundid.ldap.sdk.ResultCode;
import com.unboundid.ldap.sdk.SearchRequest;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceConfiguration;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.SourceUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.ldap.core.support.LdapContextSource;

import java.net.InetAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LdapDirectorySourceTest {

    private static final String ROOT = "dc=example,dc=test";
    // IAM's default group base, which the shipped development directories use.
    private static final String DEV = "dc=dev,dc=chthonios,dc=org";
    private static final String SEARCHER = "cn=searcher";
    private static final String PASSWORD = "searcherpass";
    // The 500 entries of a page and this many more: named enabled accounts are 6, and there is one disabled.
    private static final int BULK = 497;

    private final Searches searches = new Searches();
    private InMemoryDirectoryServer server;

    @BeforeEach
    void startDirectory() throws Exception {
        InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(ROOT, DEV);
        config.setSchema(null);
        config.addAdditionalBindCredentials(SEARCHER, PASSWORD);
        // A search that does not ask for pages fails, as it does against Active Directory.
        config.setMaxSizeLimit(500);
        config.setListenerConfigs(new InMemoryListenerConfig("ldap", InetAddress.getLoopbackAddress(), 0, null, null, null));
        config.addInMemoryOperationInterceptor(searches);
        server = new InMemoryDirectoryServer(config);
        server.importFromLDIF(true, getClass().getResource("/directory.ldif").getPath());
        for (int i = 0; i < BULK; i++) {
            Entry entry = new Entry("cn=Bulk " + i + ",ou=people," + ROOT);
            entry.addAttribute("objectClass", "user");
            entry.addAttribute("objectCategory", "person");
            entry.addAttribute("uid", "bulk" + i);
            entry.addAttribute("objectGUID", guid(i));
            entry.addAttribute("userAccountControl", "512");
            server.add(entry);
        }
        server.add("dn: " + DEV, "objectClass: domain", "dc: dev");
        server.add("dn: ou=groups," + DEV, "objectClass: organizationalUnit", "ou: groups");
        server.add("dn: cn=DG-Super,ou=groups," + DEV, "objectClass: groupOfUniqueNames", "cn: DG-Super",
                "uniqueMember: cn=Alice A,ou=people," + ROOT);
        server.startListening();
    }

    @AfterEach
    void stopDirectory() {
        server.shutDown(true);
    }

    @Test
    void scanDirectory() throws Exception {
        DirectoryScan scan = source().scan("corporate");

        assertEquals(PrincipalKind.SERVICE, kind(scan, "svc-build"));
        assertEquals(PrincipalKind.PRIVILEGED, kind(scan, "adm-alice"));
        assertEquals(PrincipalKind.PERSON, kind(scan, "bob"));
        assertFalse(subjects(scan).contains("disabled1"));
        assertEquals("alice", principal(scan, "bob").manager());
        assertNull(principal(scan, "carol").manager());
        assertNull(principal(scan, "alice").manager());
        assertTrue(group(scan, "all-staff").members().contains("bob"));
        assertEquals("staff@example.test", group(scan, "all-staff").mail());
        assertEquals(Set.of("alice", "bob"), group(scan, "all-staff").members());
        assertEquals(Set.of("alice", "bob"), group(scan, "eng").members());
        assertNull(group(scan, "eng").mail());
        // 6 named enabled accounts and the bulk, which takes more than one page of 500.
        assertEquals(503, scan.principals().size());
        assertTrue(searches.paged.get() >= 2);
        assertThrows(SourceUnavailableException.class, this::scanWithServerStopped);
    }

    @Test
    void mapsAttributes() throws Exception {
        DirectoryScan scan = source().scan("corporate");

        SourcePrincipal alice = principal(scan, "alice");
        assertEquals("04030201-0605-0807-090a-0b0c0d0e0f10", alice.anchor());
        assertEquals("Alice Anderson", alice.displayName());
        assertEquals("alice@example.test", alice.email());
        assertEquals("Chief", alice.title());
        assertEquals("Executive", alice.department());
        assertEquals("Head Office", alice.division());
        assertEquals("Example Pty", alice.company());
        assertEquals("Melbourne", alice.location());
        assertEquals("+61 3 5550 0001", alice.phone());
        assertEquals("+61 400 000 001", alice.mobile());
        assertEquals("Sydney", principal(scan, "dave").location());
        assertEquals("10101010-1010-1010-1010-101010101010", principal(scan, "bob").anchor());
    }

    @Test
    void aRefusedSearchAccountIsUnavailable() throws Exception {
        LdapContextSource wrong = context("wrong");
        DirectorySource source = factory(wrong).create(new SourceConfiguration("corporate", settings()));
        assertThrows(SourceUnavailableException.class, () -> source.scan("corporate"));
    }

    @Test
    void aPartialResultIsUnavailable() {
        searches.partial = true;
        assertThrows(SourceUnavailableException.class, () -> source().scan("corporate"));
    }

    @Test
    void theFactoryIsContributedToTheContext() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class,
                        LdapDirectoryConfiguration.class))
                .withPropertyValues("chthonios.adapter.ldap.urls=ldap://127.0.0.1:" + server.getListenPort(),
                        "chthonios.adapter.ldap.username=" + SEARCHER, "chthonios.adapter.ldap.password=" + PASSWORD,
                        "chthonios.adapter.ldap.user.searchbase=ou=people," + ROOT)
                .run(context -> {
                    DirectorySourceFactory factory = context.getBean(DirectorySourceFactory.class);
                    assertEquals("ldap", factory.type());
                    DirectorySource source = factory.create(new SourceConfiguration("corp",
                            Map.of("user-field", "uid", "active-directory", "true")));
                    assertEquals("corp", source.name());
                    DirectoryScan scan = source.scan("corporate");
                    assertEquals(501, scan.principals().size());
                    // With no group base configured, groups are read where IAM looks for them by default.
                    assertEquals(Set.of("alice"), group(scan, "DG-Super").members());
                });
    }

    @Test
    void readsSeveralUserBasesSeparatedBySemicolons() throws Exception {
        
        Map<String, String> settings = settings();
        settings.put("user-bases", "ou=people," + ROOT + " ; ou=admins," + ROOT);
        settings.remove("privileged-base");
        DirectoryScan scan = factory(context(PASSWORD)).create(new SourceConfiguration("corporate", settings))
                .scan("corporate");
        assertEquals(PrincipalKind.PERSON, kind(scan, "adm-alice"));
        assertEquals(PrincipalKind.PERSON, kind(scan, "bob"));
        assertEquals(List.of("ou=a,ou=b", "ou=c,dc=x"), LdapDirectoryFactory.bases(" ou=a,ou=b;ou=c,dc=x; "));
    }

    @Test
    void everyEntryOfAnAmbiguousSubjectIsDropped() throws Exception {
        for (String dn : List.of("cn=Dupe 1,ou=people," + ROOT, "cn=Dupe 2,ou=admins," + ROOT)) {
            Entry entry = new Entry(dn);
            entry.addAttribute("objectClass", "user");
            entry.addAttribute("objectCategory", "person");
            entry.addAttribute("uid", dn.contains("Dupe 1") ? "dupe" : "DUPE");
            entry.addAttribute("objectGUID", guid(900 + dn.length()));
            entry.addAttribute("userAccountControl", "512");
            server.add(entry);
        }
        DirectoryScan scan = source().scan("corporate");
        assertTrue(subjects(scan).stream().noneMatch(s -> s.equalsIgnoreCase("dupe")));
        assertEquals(503, scan.principals().size());
    }

    @Test
    void followsRangesOfAGroupWithManyMembers() throws Exception {
        bigGroup();
        SourceGroup big = group(source().scan("corporate"), "big");
        // 1100 names that are nobody come first, so the last 100 people arrive in the second range.
        assertEquals(498, big.members().size());
        assertTrue(big.members().contains("alice"));
        assertTrue(big.members().contains("bulk496"));
        assertTrue(searches.ranges.get() == 1);
    }

    @Test
    void readsUniqueMembers() throws Exception {
        server.add("dn: cn=unique,ou=groups," + ROOT, "objectClass: groupOfUniqueNames", "cn: unique",
                // The optional unique identifier after the name does not hide the member.
                "uniqueMember: cn=Alice A,ou=people," + ROOT + "#'0101'B",
                "uniqueMember: cn=Bob B,ou=people," + ROOT,
                "uniqueMember: cn=eng,ou=groups," + ROOT);
        assertEquals(Set.of("alice", "bob"), group(source().scan("corporate"), "unique").members());
    }

    @Test
    void followsRangesOfUniqueMembers() throws Exception {
        bigGroup("uniqueMember");
        SourceGroup big = group(source().scan("corporate"), "big");
        assertEquals(498, big.members().size());
        assertTrue(big.members().contains("bulk496"));
        assertEquals(1, searches.ranges.get());
    }

    @Test
    void aRangeThatDoesNotComeIsUnavailable() throws Exception {
        bigGroup();
        searches.dropRanges = true;
        assertThrows(SourceUnavailableException.class, () -> source().scan("corporate"));
    }

    @Test
    void aReferralIsUnavailable() {
        searches.referral = true;
        assertThrows(SourceUnavailableException.class, () -> source().scan("corporate"));
    }

    @Test
    void aSearchReferenceIsUnavailable() {
        searches.reference = true;
        assertThrows(SourceUnavailableException.class, () -> source().scan("corporate"));
    }

    private void bigGroup() throws Exception {
        bigGroup("member");
    }

    private void bigGroup(String attribute) throws Exception {
        List<String> members = new java.util.ArrayList<>();
        for (int i = 0; i < 1100; i++) {
            members.add("cn=Nobody " + i + ",ou=people," + ROOT);
        }
        members.add("cn=Alice A,ou=people," + ROOT);
        for (int i = 0; i < BULK; i++) {
            members.add("cn=Bulk " + i + ",ou=people," + ROOT);
        }
        Entry group = new Entry("cn=big,ou=groups," + ROOT);
        group.addAttribute("objectClass", attribute.equals("member") ? "group" : "groupOfUniqueNames");
        group.addAttribute("cn", "big");
        group.addAttribute(attribute, members);
        server.add(group);
    }

    private void scanWithServerStopped() throws Exception {
        DirectorySource source = source();
        server.shutDown(true);
        source.scan("corporate");
    }

    private DirectorySource source() throws Exception {
        return factory(context(PASSWORD)).create(new SourceConfiguration("corporate", settings()));
    }

    private static Map<String, String> settings() {
        Map<String, String> settings = new HashMap<>();
        settings.put("user-bases", "ou=people," + ROOT);
        settings.put("service-base", "ou=services," + ROOT);
        settings.put("privileged-base", "ou=admins," + ROOT);
        settings.put("group-base", "ou=groups," + ROOT);
        settings.put("user-field", "uid");
        settings.put("active-directory", "true");
        return settings;
    }

    private static LdapDirectoryFactory factory(LdapContextSource context) {
        return new LdapDirectoryFactory(context, Map.of(), true, Map.of());
    }

    private LdapContextSource context(String password) throws Exception {
        LdapContextSource context = new LdapContextSource();
        context.setUrl("ldap://127.0.0.1:" + server.getListenPort());
        context.setUserDn(SEARCHER);
        context.setPassword(password);
        context.afterPropertiesSet();
        return context;
    }

    private static byte[] guid(int i) {
        byte[] bytes = new byte[16];
        bytes[0] = (byte) i;
        bytes[1] = (byte) (i >> 8);
        bytes[15] = (byte) 0x7f;
        return bytes;
    }

    private static List<String> subjects(DirectoryScan scan) {
        return scan.principals().stream().map(SourcePrincipal::subject).toList();
    }

    private static SourcePrincipal principal(DirectoryScan scan, String subject) {
        return scan.principals().stream().filter(p -> p.subject().equals(subject)).findFirst().orElseThrow();
    }

    private static PrincipalKind kind(DirectoryScan scan, String subject) {
        return principal(scan, subject).kind();
    }

    private static SourceGroup group(DirectoryScan scan, String name) {
        return scan.groups().stream().filter(g -> g.name().equals(name)).findFirst().orElseThrow();
    }

    /**
     * The in-memory server cannot evaluate Active Directory's bit rule, so a disabled account is told by its
     * {@code userAccountControl} instead. It also counts the paged searches.
     */
    private static final class Searches extends InMemoryOperationInterceptor {

        private final java.util.concurrent.atomic.AtomicInteger paged = new java.util.concurrent.atomic.AtomicInteger();
        private final List<Filter> seen = new CopyOnWriteArrayList<>();
        private volatile boolean partial;
        private volatile boolean referral;
        private volatile boolean reference;
        private volatile boolean dropRanges;
        private final java.util.concurrent.atomic.AtomicInteger ranges = new java.util.concurrent.atomic.AtomicInteger();
        // Where the range that a search asked for starts, by connection and message.
        private final Map<String, Integer> starts = new java.util.concurrent.ConcurrentHashMap<>();

        @Override
        public void processSearchRequest(InMemoryInterceptedSearchRequest request) throws LDAPException {
            ReadOnlySearchRequest original = request.getRequest();
            seen.add(original.getFilter());
            if (original.getControl("1.2.840.113556.1.4.319") != null) {
                paged.incrementAndGet();
            }
            if (referral) {
                throw new LDAPException(ResultCode.REFERRAL, "referral", null,
                        new String[] {"ldap://elsewhere.invalid/" + ROOT});
            }
            if (reference) {
                request.sendSearchReference(new com.unboundid.ldap.sdk.SearchResultReference(
                        new String[] {"ldap://elsewhere.invalid/" + ROOT}, null));
            }
            if (partial) {
                throw new LDAPException(ResultCode.valueOf(9), "partial results");
            }
            List<String> asked = original.getAttributeList();
            String key = request.getConnectionID() + ":" + request.getMessageID();
            asked.stream().filter(a -> a.toLowerCase(java.util.Locale.ROOT).matches("(unique)?member;range=.*"))
                    .findFirst().ifPresent(a -> {
                        ranges.incrementAndGet();
                        SearchRequest plain = original.duplicate();
                        plain.setAttributes(a.substring(0, a.indexOf(';')));
                        starts.put(key, Integer.parseInt(a.substring(a.indexOf('=') + 1, a.indexOf('-'))));
                        request.setRequest(plain);
                    });
            if (asked.stream().anyMatch(a -> a.equalsIgnoreCase("member") || a.equalsIgnoreCase("uniqueMember"))) {
                starts.put(key, 0);
            }
            Filter filter = request.getRequest().getFilter();
            if (filter.getFilterType() == Filter.FILTER_TYPE_AND) {
                SearchRequest plain = request.getRequest().duplicate();
                plain.setFilter(Filter.createANDFilter(Stream.of(filter.getComponents())
                        .map(part -> part.getFilterType() == Filter.FILTER_TYPE_NOT
                                ? Filter.createNOTFilter(Filter.createEqualityFilter("userAccountControl", "514"))
                                : part).toList()));
                request.setRequest(plain);
            }
        }

        /** Answers a group of more than 1500 members in ranges of 1500, as Active Directory does. */
        @Override
        public void processSearchEntry(com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSearchEntry result) {
            Integer start = starts.get(result.getConnectionID() + ":" + result.getMessageID());
            Entry entry = result.getSearchEntry().duplicate();
            for (String attribute : List.of("member", "uniqueMember")) {
                String[] all = entry.getAttributeValues(attribute);
                if (start == null || all == null || all.length <= 1500) {
                    continue;
                }
                entry.removeAttribute(attribute);
                if (dropRanges && start > 0) {
                    continue;
                }
                int end = Math.min(start + 1500, all.length);
                String id = attribute + ";range=" + start + "-" + (end == all.length ? "*" : String.valueOf(end - 1));
                entry.addAttribute(id, java.util.Arrays.copyOfRange(all, start, end));
            }
            result.setSearchEntry(entry);
        }
    }
}
