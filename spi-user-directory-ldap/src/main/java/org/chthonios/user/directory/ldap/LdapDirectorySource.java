package org.chthonios.user.directory.ldap;

import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.SourceUnavailableException;
import org.springframework.ldap.NamingException;
import org.springframework.ldap.control.PagedResultsControlExchangeDirContextProcessor;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.ldap.core.NameClassPairCallbackHandler;
import org.springframework.ldap.core.support.LdapContextSource;
import org.springframework.ldap.core.support.SingleContextSource;
import org.springframework.ldap.filter.AndFilter;
import org.springframework.ldap.filter.EqualsFilter;
import org.springframework.ldap.filter.HardcodedFilter;
import org.springframework.ldap.filter.PresentFilter;
import org.springframework.ldap.support.LdapUtils;

import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import javax.naming.ldap.LdapName;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Reads the people, service accounts, privileged accounts and groups of one LDAP or Active Directory server. The
 * server is only read. When it cannot answer in full, for any reason including a refusal of the search account, a
 * referral or a partial result, the scan fails with a {@link SourceUnavailableException}, so a short answer is never
 * taken for a directory that shrank.
 *
 * @since 1.0.0
 */
public final class LdapDirectorySource implements DirectorySource {

    // Active Directory returns at most 1000 entries to a search that does not ask for pages.
    private static final int PAGE_SIZE = 500;
    private static final int COMPLETE = -1;
    private static final int NO_RANGE = -2;

    // Spring's EqualsFilter refuses the matching rule in these attribute descriptions.
    private static final HardcodedFilter ENABLED = new HardcodedFilter("(!(userAccountControl:1.2.840.113556.1.4.803:=2))");
    private static final EqualsFilter CATEGORY = new EqualsFilter("objectCategory", "person");
    private static final EqualsFilter CLASS = new EqualsFilter("objectClass", "user");
    // Active Directory and groupOfNames list members in member, groupOfUniqueNames in uniqueMember.
    private static final String MEMBER = "member";
    private static final String UNIQUE_MEMBER = "uniqueMember";
    private static final Pattern OPTIONAL_UID = Pattern.compile("#'[01]*'B$");
    private static final HardcodedFilter GROUPS = new HardcodedFilter(
            "(|(objectClass=group)(objectClass=groupOfNames)(objectClass=groupOfUniqueNames))");

    /**
     * Where and how to look in the directory. Bases are relative to the base of the context source, when it has one.
     *
     * @param userBases       where people are found
     * @param serviceBase     where service accounts are found, or null
     * @param privilegedBase  where privileged accounts are found, or null
     * @param groupBase       where groups are found, or null for none
     * @param userField       the attribute that holds the subject
     * @param anchorField     the immutable attribute that tells one account from a reused name
     * @param activeDirectory whether to use Active Directory's own filters
     */
    public record Settings(List<LdapName> userBases, LdapName serviceBase, LdapName privilegedBase,
                           LdapName groupBase, String userField, String anchorField, boolean activeDirectory) {
    }

    private final String name;
    private final LdapContextSource context;
    private final Settings settings;

    /**
     * @param name     the instance name that the catalog configured
     * @param context  connects to the directory as the search account
     * @param settings where and how to look
     */
    public LdapDirectorySource(String name, LdapContextSource context, Settings settings) {
        this.name = name;
        this.context = context;
        this.settings = settings;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public DirectoryScan scan(String realm) throws SourceUnavailableException {
        try {
            return asking(this::read);
        } catch (RuntimeException e) {
            throw new SourceUnavailableException("The directory could not be read in full", e);
        }
    }

    private DirectoryScan read() {
        SingleContextSource connection = new SingleContextSource(context.getReadOnlyContext());
        try {
            LdapTemplate template = new LdapTemplate(connection);
            template.setIgnoreSizeLimitExceededException(false);
            Map<LdapName, Entry> entries = new LinkedHashMap<>();
            read(template, settings.userBases(), PrincipalKind.PERSON, entries);
            read(template, listOf(settings.privilegedBase()), PrincipalKind.PRIVILEGED, entries);
            read(template, listOf(settings.serviceBase()), PrincipalKind.SERVICE, entries);

            Map<String, Integer> counts = new HashMap<>();
            entries.values().forEach(entry -> counts.merge(entry.subject.toLowerCase(Locale.ROOT), 1, Integer::sum));
            // Two accounts with one name leave no telling which is which, so neither is offered.
            entries.values().removeIf(entry -> counts.get(entry.subject.toLowerCase(Locale.ROOT)) > 1);

            Map<LdapName, String> subjects = new HashMap<>();
            entries.forEach((dn, entry) -> subjects.put(dn, entry.subject));
            List<SourcePrincipal> principals = new ArrayList<>();
            entries.forEach((dn, entry) -> principals.add(entry.principal(subjects)));
            return new DirectoryScan(principals, groups(template, subjects));
        } finally {
            connection.destroy();
        }
    }

    private void read(LdapTemplate template, List<LdapName> bases, PrincipalKind kind, Map<LdapName, Entry> entries) {
        String filter = people();
        for (LdapName base : bases) {
            pages(template, base, filter, controls(userAttributes()), result -> {
                Attributes attributes = result.getAttributes();
                String subject = first(attributes, settings.userField());
                String anchor = anchor(attributes.get(settings.anchorField()));
                if (subject == null || anchor == null) {
                    return;
                }
                entries.merge(LdapUtils.newLdapName(result.getNameInNamespace()),
                        new Entry(subject, anchor, kind, base.size(), attributes), Entry::closest);
            });
        }
    }

    private String people() {
        AndFilter filter = new AndFilter().and(new PresentFilter(settings.userField()));
        if (settings.activeDirectory()) {
            filter.and(CATEGORY).and(CLASS).and(ENABLED);
        }
        return filter.encode();
    }

    private List<SourceGroup> groups(LdapTemplate template, Map<LdapName, String> subjects) {
        if (settings.groupBase() == null) {
            return List.of();
        }
        Map<LdapName, String> names = new LinkedHashMap<>();
        Map<LdapName, String> mails = new HashMap<>();
        Map<LdapName, List<LdapName>> members = new HashMap<>();
        Map<LdapName, Map<String, Integer>> unfinished = new LinkedHashMap<>();
        pages(template, settings.groupBase(), GROUPS.encode(), controls("cn", "mail", MEMBER, UNIQUE_MEMBER), result -> {
            Attributes attributes = result.getAttributes();
            String cn = first(attributes, "cn");
            if (cn == null) {
                return;
            }
            LdapName dn = LdapUtils.newLdapName(result.getNameInNamespace());
            names.put(dn, cn);
            mails.put(dn, first(attributes, "mail"));
            List<LdapName> direct = new ArrayList<>();
            addMembers(attributes, direct).forEach((attribute, next) -> {
                if (next != COMPLETE) {
                    unfinished.computeIfAbsent(dn, ignored -> new LinkedHashMap<>()).put(attribute, next);
                }
            });
            members.put(dn, direct);
        });
        // Active Directory answers a group of more than about 1500 members in ranges. Reading only the first would
        // pass a short membership as the whole of it.
        unfinished.forEach((dn, ranges) -> ranges.forEach((attribute, next) ->
                followRanges(template, dn, attribute, next, members.get(dn))));
        List<SourceGroup> groups = new ArrayList<>();
        names.forEach((dn, cn) -> groups.add(new SourceGroup(cn, mails.get(dn), transitive(dn, members, subjects))));
        return groups;
    }

    /** Adds the members that the attributes hold, and returns where the next range of each member attribute that
     * came in ranges starts, by attribute: {@code COMPLETE} when its last range came. An attribute that came whole
     * has no entry. */
    private static Map<String, Integer> addMembers(Attributes attributes, List<LdapName> into)
            throws javax.naming.NamingException {
        Map<String, Integer> next = new HashMap<>();
        var all = attributes.getAll();
        while (all.hasMore()) {
            Attribute attribute = all.next();
            String id = attribute.getID();
            int options = id.indexOf(';');
            String type = memberAttribute(options < 0 ? id : id.substring(0, options));
            String range = options < 0 ? null : id.substring(options + 1).toLowerCase(Locale.ROOT);
            if (type == null || range != null && !range.startsWith("range=")) {
                continue;
            }
            for (int i = 0; i < attribute.size(); i++) {
                if (attribute.get(i) instanceof String value && member(value) != null) {
                    into.add(member(value));
                }
            }
            if (range != null) {
                String end = range.substring(range.indexOf('-') + 1);
                next.put(type, end.equals("*") ? COMPLETE : Integer.parseInt(end) + 1);
            }
        }
        return next;
    }

    /** The member attribute that the description names, in its usual spelling, or null for another attribute. */
    private static String memberAttribute(String description) {
        return MEMBER.equalsIgnoreCase(description) ? MEMBER
                : UNIQUE_MEMBER.equalsIgnoreCase(description) ? UNIQUE_MEMBER : null;
    }

    private void followRanges(LdapTemplate template, LdapName group, String attribute, int start,
                              List<LdapName> into) {
        int next = start;
        while (next != COMPLETE) {
            int from = next;
            int[] following = {NO_RANGE};
            LdapName base = context.getBaseLdapName();
            LdapName relative = group.startsWith(base) ? LdapUtils.removeFirst(group, base) : group;
            NameClassPairCallbackHandler handler = entry -> {
                Attributes attributes = ((SearchResult) entry).getAttributes();
                following[0] = addMembers(attributes, into).getOrDefault(attribute, NO_RANGE);
            };
            SearchControls controls = new SearchControls();
            controls.setSearchScope(SearchControls.OBJECT_SCOPE);
            controls.setReturningAttributes(new String[] {attribute + ";range=" + from + "-*"});
            template.search(relative, "(objectClass=*)", controls, handler);
            // A range that did not come back, or did not advance, cannot be completed.
            if (following[0] == NO_RANGE || following[0] != COMPLETE && following[0] <= from) {
                throw new IllegalStateException("A range of group members could not be read");
            }
            next = following[0];
        }
    }

    // A group lists the groups inside it as members, and groups may contain each other.
    private static Set<String> transitive(LdapName group, Map<LdapName, List<LdapName>> members,
                                          Map<LdapName, String> subjects) {
        Set<String> result = new LinkedHashSet<>();
        Set<LdapName> seen = new HashSet<>(Set.of(group));
        ArrayDeque<LdapName> pending = new ArrayDeque<>(members.get(group));
        while (!pending.isEmpty()) {
            LdapName member = pending.poll();
            if (subjects.containsKey(member)) {
                result.add(subjects.get(member));
            } else if (members.containsKey(member) && seen.add(member)) {
                pending.addAll(members.get(member));
            }
        }
        return result;
    }

    /** Runs one search to its last page on the connection of the template. */
    private void pages(LdapTemplate template, LdapName base, String filter, SearchControls controls,
                       Visitor visitor) {
        PagedResultsControlExchangeDirContextProcessor pages =
                new PagedResultsControlExchangeDirContextProcessor(PAGE_SIZE);
        do {
            Object before = pages.getExchange();
            NameClassPairCallbackHandler handler = entry -> visitor.visit((SearchResult) entry);
            template.search(base, filter, controls, handler, pages);
            // Without the paging reply there is no telling whether more entries follow, and asking again with the
            // same cookie would never end.
            if (pages.getExchange() == before) {
                throw new IllegalStateException("The directory did not answer in pages");
            }
        } while (pages.hasMore());
    }

    private interface Visitor {
        /** Handles one search result. */
        void visit(SearchResult result) throws javax.naming.NamingException;
    }

    private static <T> T asking(Supplier<T> question) {
        try {
            return question.get();
        } catch (NamingException e) {
            throw new IllegalStateException("The directory could not answer", e);
        }
    }

    private String[] userAttributes() {
        return new String[] {settings.userField(), settings.anchorField(), "displayName", "mail", "title",
                "department", "division", "company", "physicalDeliveryOfficeName", "l", "telephoneNumber", "mobile",
                "manager"};
    }

    private static SearchControls controls(String... attributes) {
        SearchControls controls = new SearchControls();
        controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        controls.setReturningAttributes(attributes);
        return controls;
    }

    // A uniqueMember value may end in an optional unique identifier, such as #'0101'B, after the name.
    private static LdapName member(String value) {
        return dn(OPTIONAL_UID.matcher(value).replaceFirst(""));
    }

    // A malformed name refers to nobody, and must not fail the scan.
    private static LdapName dn(String name) {
        try {
            return LdapUtils.newLdapName(name);
        } catch (org.springframework.ldap.InvalidNameException e) {
            return null;
        }
    }

    private static List<LdapName> listOf(LdapName base) {
        return base == null ? List.of() : List.of(base);
    }

    // objectGUID is binary, in Active Directory's byte order: the first three fields are little-endian.
    private static String anchor(Attribute attribute) throws javax.naming.NamingException {
        Object value = attribute == null || attribute.size() == 0 ? null : attribute.get(0);
        if (value instanceof String text) {
            return text.isBlank() ? null : text;
        }
        if (value instanceof byte[] bytes && bytes.length == 16) {
            String hex = HexFormat.of().formatHex(bytes);
            return hex.substring(6, 8) + hex.substring(4, 6) + hex.substring(2, 4) + hex.substring(0, 2) + "-"
                    + hex.substring(10, 12) + hex.substring(8, 10) + "-" + hex.substring(14, 16)
                    + hex.substring(12, 14) + "-" + hex.substring(16, 20) + "-" + hex.substring(20);
        }
        return value instanceof byte[] bytes && bytes.length > 0 ? HexFormat.of().formatHex(bytes) : null;
    }

    private static String first(Attributes attributes, String name) throws javax.naming.NamingException {
        return values(attributes, name).stream().filter(value -> !value.isBlank()).findFirst().orElse(null);
    }

    private static List<String> values(Attributes attributes, String name) throws javax.naming.NamingException {
        List<String> values = new ArrayList<>();
        Attribute attribute = attributes.get(name);
        for (int i = 0; attribute != null && i < attribute.size(); i++) {
            if (attribute.get(i) instanceof String value) {
                values.add(value);
            }
        }
        return values;
    }

    /** An account and the depth of the base it was found in, where the closest of nested bases decides its kind. */
    private record Entry(String subject, String anchor, PrincipalKind kind, int baseDepth, Attributes attributes) {

        private Entry closest(Entry other) {
            return other.baseDepth > baseDepth ? other : this;
        }

        private SourcePrincipal principal(Map<LdapName, String> subjects) {
            try {
                String office = first(attributes, "physicalDeliveryOfficeName");
                String manager = first(attributes, "manager");
                return new SourcePrincipal(subject, anchor, kind, first(attributes, "displayName"),
                        first(attributes, "mail"), first(attributes, "title"), first(attributes, "department"),
                        first(attributes, "division"), first(attributes, "company"),
                        office != null ? office : first(attributes, "l"), first(attributes, "telephoneNumber"),
                        first(attributes, "mobile"),
                        manager == null || dn(manager) == null ? null : subjects.get(dn(manager)));
            } catch (javax.naming.NamingException e) {
                throw new IllegalStateException("The directory could not answer", e);
            }
        }
    }
}
