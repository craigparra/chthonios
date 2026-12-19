package org.chthonios.iam.realm.user;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ldap.AuthenticationException;
import org.springframework.ldap.AuthenticationNotSupportedException;
import org.springframework.ldap.InvalidAttributeValueException;
import org.springframework.ldap.NameNotFoundException;
import org.springframework.ldap.NamingException;
import org.springframework.ldap.NoPermissionException;
import org.springframework.ldap.OperationNotSupportedException;
import org.springframework.ldap.PartialResultException;
import org.springframework.ldap.ServiceUnavailableException;
import org.springframework.ldap.control.PagedResultsControlExchangeDirContextProcessor;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.ldap.core.support.LdapContextSource;
import org.springframework.ldap.core.support.SingleContextSource;
import org.springframework.ldap.filter.AndFilter;
import org.springframework.ldap.filter.EqualsFilter;
import org.springframework.ldap.filter.Filter;
import org.springframework.ldap.filter.HardcodedFilter;
import org.springframework.ldap.filter.OrFilter;
import org.springframework.ldap.query.LdapQueryBuilder;
import org.springframework.ldap.support.LdapUtils;

import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import javax.naming.ldap.LdapName;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The users of a directory. A password is checked by binding as the user, and groups include those reached through
 * other groups. Usernames ignore case and keep the directory's spelling. Anything that stops the directory from
 * answering in full, including a refusal of IAM's own search account, is a {@link SourceUnavailableException}, so it
 * is never mistaken for an unknown user, a wrong password or a shorter list of groups.
 *
 * @since 1.0.0
 */
public final class LdapSource implements UserSource {

    /** The name realms list this source under. */
    public static final String NAME = "ldap";

    private static final Logger LOG = LoggerFactory.getLogger(LdapSource.class);

    // Active Directory returns at most 1000 entries to a search that does not ask for pages.
    private static final int PAGE_SIZE = 500;
    private static final int GROUPS_PER_SEARCH = 100;

    // Spring's EqualsFilter refuses the matching rule in these attribute descriptions.
    private static final Filter ENABLED = new HardcodedFilter("(!(userAccountControl:1.2.840.113556.1.4.803:=2))");
    // Computers and managed service accounts are users too by their class, and contacts are people by their category.
    private static final Filter CATEGORY = new EqualsFilter("objectCategory", "person");
    private static final Filter CLASS = new EqualsFilter("objectClass", "user");
    private static final String MEMBER_IN_CHAIN = "(member:1.2.840.113556.1.4.1941:={0})";

    private static final String USER_BASE_PROPERTIES =
            "chthonios.adapter.ldap.user.searchbase or chthonios.adapter.ldap.user.searchbase.privileged";
    private static final String SERVICE_BASE_PROPERTY = "chthonios.adapter.ldap.user.searchbase.service.accounts";
    private static final String GROUP_BASE_PROPERTY = "chthonios.adapter.ldap.group.searchbase";

    private static final String REFERRAL_RESULT = "[LDAP: error code 10 ";
    private static final String REFERENCES_LEFT = "Unprocessed Continuation Reference(s)";

    private final LdapContextSource context;
    private final Settings settings;
    private final Set<LdapName> bases = new LinkedHashSet<>();
    private final LdapName serviceAccountBase;
    private final LdapName groupBase;
    private final Set<LdapName> missingBases = ConcurrentHashMap.newKeySet();

    /**
     * Where and how to look in the directory. Bases are relative to the base of the context source, when it has one.
     *
     * @param userBases          where people are found
     * @param serviceAccountBase where service accounts are found. When bases are nested, the closest one to an entry
     *                           decides whether it is a service account. When this is null, blank or one of
     *                           {@code userBases}, nobody is
     * @param userField          the attribute that holds the username
     * @param groupBase          where groups are found
     * @param memberField        the group attribute that lists members; Active Directory always uses {@code member}
     * @param activeDirectory    whether to use Active Directory's own matching rules
     */
    public record Settings(List<String> userBases, String serviceAccountBase, String userField,
                           String groupBase, String memberField, boolean activeDirectory) {
    }

    /**
     * @param context  connects to the directory as IAM's search account
     * @param settings where and how to look
     */
    public LdapSource(LdapContextSource context, Settings settings) {
        this.context = context;
        this.settings = settings;
        this.groupBase = LdapUtils.newLdapName(settings.groupBase());
        settings.userBases().forEach(base -> bases.add(LdapUtils.newLdapName(base)));
        String services = settings.serviceAccountBase();
        LdapName serviceBase = services == null || services.isBlank() ? null : LdapUtils.newLdapName(services);
        this.serviceAccountBase = serviceBase != null && bases.add(serviceBase) ? serviceBase : null;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Optional<RealmUser> find(String username) {
        Map<LdapName, Found> matches = lookup(username);
        if (matches.size() > 1) {
            throw new DuplicateUserException("The directory has several entries for one username");
        }
        return theOnly(matches).map(Found::user);
    }

    @Override
    public boolean passwordMatches(RealmUser user, String password) {
        // A bind with a DN and no password succeeds as an anonymous one.
        if (password == null || password.isBlank()) {
            return false;
        }
        return theOnly(lookup(user.username())).map(found -> binds(found.dn(), password)).orElse(false);
    }

    @Override
    public Set<String> groups(RealmUser user) {
        return theOnly(lookup(user.username())).map(found -> search(template -> settings.activeDirectory()
                ? groupsInChain(template, found.dn()) : groupsStepByStep(template, found.dn()))).orElse(Set.of());
    }

    /** The user directory reads the directory itself, through its own {@code ldap} source. */
    @Override
    public List<RealmUser> list() {
        throw new UnsupportedOperationException("The user directory reads LDAP users itself");
    }

    // Resolve by immutable attribute. Use the same entry for nested groups, even across a rename.
    /** Returns the one person with an attribute value. Refuses no match, several matches and service accounts. */
    LdapLink.Match match(String attribute, String value) {
        if (attribute.equalsIgnoreCase(settings.userField())) {
            throw new ProviderAdmission.Denied();
        }
        Filter filter = "objectSid".equalsIgnoreCase(attribute) ? sidFilter(value) : new EqualsFilter(attribute, value);
        var matches = lookup(filter, null);
        Found found = theOnly(matches).orElseThrow(ProviderAdmission.Denied::new);
        if (found.user().serviceAccount()) {
            throw new ProviderAdmission.Denied();
        }
        return new LdapLink.Match(found.user(), () -> search(template -> settings.activeDirectory()
                ? groupsInChain(template, found.dn()) : groupsStepByStep(template, found.dn())));
    }

    // LDAP objectSid is binary. The authority occupies six big-endian bytes, followed
    // by unsigned little-endian subauthorities. Only escaped bytes enter the filter.
    private static Filter sidFilter(String value) {
        if (value == null || !value.matches("S-1-[0-9]{1,15}(-[0-9]{1,10}){1,15}")) {
            throw new ProviderAdmission.Denied();
        }
        String[] parts = value.split("-");
        long authority = Long.parseLong(parts[2]);
        if (authority >= (1L << 48)) {
            throw new ProviderAdmission.Denied();
        }
        int count = parts.length - 3;
        var sid = ByteBuffer.allocate(8 + 4 * count);
        sid.putLong(authority).put(0, (byte) 1).put(1, (byte) count).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 3; i < parts.length; i++) {
            long subauthority = Long.parseLong(parts[i]);
            if (subauthority > 0xffff_ffffL) {
                throw new ProviderAdmission.Denied();
            }
            sid.putInt((int) subauthority);
        }
        return new HardcodedFilter("(objectSid=" + HexFormat.of().withPrefix("\\").formatHex(sid.array()) + ")");
    }

    @Override
    public String toString() {
        return "LdapSource[settings=" + settings + "]";
    }

    private static Optional<Found> theOnly(Map<LdapName, Found> matches) {
        return matches.size() == 1 ? Optional.of(matches.values().iterator().next()) : Optional.empty();
    }

    private Map<LdapName, Found> lookup(String username) {
        if (username == null || username.isBlank()) {
            return Map.of();
        }
        return lookup(new EqualsFilter(settings.userField(), username), username);
    }

    private Map<LdapName, Found> lookup(Filter named, String username) {
        String filter = (settings.activeDirectory() ? new AndFilter().and(named).and(CATEGORY).and(CLASS).and(ENABLED)
                : named).encode();
        SearchControls controls = controls(settings.userField(), "displayName", "cn", "mail");
        Map<LdapName, Found> matches = new LinkedHashMap<>();
        search(template -> {
            for (LdapName base : bases) {
                boolean services = base.equals(serviceAccountBase);
                inBase(base, services ? SERVICE_BASE_PROPERTY : USER_BASE_PROPERTIES, () ->
                        template.search(base, filter, controls, entry -> {
                            SearchResult result = (SearchResult) entry;
                            String dn = result.getNameInNamespace();
                            String name = username == null ? first(result.getAttributes(), settings.userField()) : username;
                            if (name == null) {
                                throw new ProviderAdmission.Denied();
                            }
                            user(result.getAttributes(), name, services).ifPresent(user -> matches.merge(
                                    LdapUtils.newLdapName(dn), new Found(dn, user, base.size()), Found::closest));
                        }));
            }
            return null;
        });
        if (username != null && matches.size() > 1) {
            LOG.warn("The directory has {} entries for user '{}', so none of them can be used: {}", matches.size(),
                    username, matches.keySet());
        }
        return matches;
    }

    // Directories may match more loosely than case, for example on spaces or accents. Only a value that is the
    // requested name is this user.
    private Optional<RealmUser> user(Attributes attributes, String username, boolean serviceAccount)
            throws javax.naming.NamingException {
        String key = username.toLowerCase(Locale.ROOT);
        Optional<String> spelling = values(attributes, settings.userField()).stream()
                .filter(value -> value.toLowerCase(Locale.ROOT).equals(key)).findFirst();
        if (spelling.isEmpty()) {
            return Optional.empty();
        }
        String displayName = first(attributes, "displayName");
        return Optional.of(new RealmUser(spelling.get(), NAME, serviceAccount,
                displayName != null ? displayName : first(attributes, "cn"), first(attributes, "mail")));
    }

    private boolean binds(String dn, String password) {
        return asking(() -> {
            try {
                // This call never uses a pooled connection, so the directory always checks the password.
                LdapUtils.closeContext(context.getContext(dn, password));
                return true;
            } catch (AuthenticationException | AuthenticationNotSupportedException | NoPermissionException
                     | OperationNotSupportedException | InvalidAttributeValueException | NameNotFoundException e) {
                // Directories use all of these to refuse one account: a wrong password, no password set, locked,
                // inactive, too many attempts or just deleted.
                LOG.debug("The directory refused to bind '{}': {}", dn, e.getMessage());
                return false;
            }
        });
    }

    private Set<String> groupsInChain(LdapTemplate template, String userDn) {
        Set<String> names = new HashSet<>();
        groupSearch(template, LdapQueryBuilder.query().filter(MEMBER_IN_CHAIN, userDn).filter(), names);
        return names;
    }

    private Set<String> groupsStepByStep(LdapTemplate template, String userDn) {
        Set<String> names = new HashSet<>();
        Set<LdapName> seen = new HashSet<>();
        List<String> members = List.of(userDn);
        while (!members.isEmpty()) {
            List<String> found = new ArrayList<>();
            for (int from = 0; from < members.size(); from += GROUPS_PER_SEARCH) {
                OrFilter anyMember = new OrFilter();
                members.subList(from, Math.min(from + GROUPS_PER_SEARCH, members.size()))
                        .forEach(dn -> anyMember.or(new EqualsFilter(settings.memberField(), dn)));
                groupSearch(template, anyMember, names).stream()
                        .filter(dn -> seen.add(LdapUtils.newLdapName(dn))).forEach(found::add);
            }
            members = found;
        }
        return names;
    }

    /** Adds the names of the matching groups to {@code names} and returns their DNs. */
    private List<String> groupSearch(LdapTemplate template, Filter filter, Set<String> names) {
        List<String> dns = new ArrayList<>();
        PagedResultsControlExchangeDirContextProcessor pages =
                new PagedResultsControlExchangeDirContextProcessor(PAGE_SIZE);
        do {
            Object before = pages.getExchange();
            inBase(groupBase, GROUP_BASE_PROPERTY, () ->
                    template.search(groupBase, filter.encode(), controls("cn"), entry -> {
                        SearchResult result = (SearchResult) entry;
                        dns.add(result.getNameInNamespace());
                        names.addAll(values(result.getAttributes(), "cn"));
                    }, pages));
            // Without the paging reply there is no telling whether more groups follow, and asking again with the
            // same cookie would never end.
            if (pages.getExchange() == before) {
                throw new ServiceUnavailableException(
                        new javax.naming.ServiceUnavailableException("The directory did not answer in pages"));
            }
        } while (pages.hasMore());
        return dns;
    }

    /** Runs searches on one connection, which paging needs, and always closes it. */
    private <T> T search(Function<LdapTemplate, T> searches) {
        return asking(() -> {
            SingleContextSource connection = new SingleContextSource(context.getReadOnlyContext());
            try {
                LdapTemplate template = new LdapTemplate(connection);
                template.setIgnoreSizeLimitExceededException(false);
                return searches.apply(template);
            } finally {
                connection.destroy();
            }
        });
    }

    /** Runs a search, and says what to fix when the directory does not hold its base. */
    private void inBase(LdapName base, String property, Runnable search) {
        try {
            search.run();
        } catch (NameNotFoundException e) {
            throw missing(base, property, e);
        } catch (PartialResultException e) {
            // Active Directory refers a search of a base outside its own domains elsewhere, and also ends a search from
            // a domain root with references to its other partitions. Those are ignored: the entries it holds have
            // been read. JNDI reports both with this exception after the last entry, and only the text differs. Any
            // other text may mean that entries are missing.
            if (e.getMessage() != null && e.getMessage().startsWith(REFERRAL_RESULT)) {
                throw missing(base, property, e);
            }
            if (!REFERENCES_LEFT.equals(e.getMessage())) {
                throw e;
            }
        }
        missingBases.remove(base);
    }

    private SourceUnavailableException missing(LdapName base, String property, NamingException cause) {
        String message = "The directory has no entry '" + base + "' that the search account can see; check " + property;
        // Anyone who can try to sign in gets here, so a repeat must not fill the log.
        if (missingBases.add(base)) {
            LOG.error(message);
        }
        return new SourceUnavailableException(message, cause);
    }

    private static <T> T asking(Supplier<T> question) {
        try {
            return question.get();
        } catch (NamingException e) {
            throw new SourceUnavailableException("The directory could not answer", e);
        }
    }

    private static SearchControls controls(String... attributes) {
        SearchControls controls = new SearchControls();
        controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        controls.setReturningAttributes(attributes);
        return controls;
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

    /**
     * An entry, and the depth of the base it was found in. Bases that hold the same entry are nested, so their depths
     * differ, except when an alias leads to it; then it is not a service account.
     */
    private record Found(String dn, RealmUser user, int baseDepth) {

        private Found closest(Found other) {
            if (baseDepth == other.baseDepth) {
                return user.serviceAccount() ? other : this;
            }
            return baseDepth > other.baseDepth ? this : other;
        }
    }
}
