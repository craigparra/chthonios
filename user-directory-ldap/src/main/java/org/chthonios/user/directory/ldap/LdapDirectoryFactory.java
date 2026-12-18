package org.chthonios.user.directory.ldap;

import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.SourceConfiguration;
import org.springframework.ldap.core.support.LdapContextSource;
import org.springframework.ldap.support.LdapUtils;

import javax.naming.Context;
import javax.naming.ldap.LdapName;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Creates {@code ldap} directory sources over the one directory that {@code chthonios.adapter.ldap} describes.
 * Settings are {@code user-bases} (comma separated), {@code service-base}, {@code privileged-base}, {@code group-base},
 * {@code user-field} (default {@code sAMAccountName}), {@code anchor-field} (default {@code objectGUID}) and
 * {@code active-directory}.
 *
 * @since 1.0.0
 */
public final class LdapDirectoryFactory implements DirectorySourceFactory {

    /** The type that directory instances name to use this factory. */
    public static final String TYPE = "ldap";

    private static final String TIMEOUT_MILLIS = "5000";

    private final LdapContextSource shared;
    private final Map<String, String> baseEnvironment;
    private final boolean activeDirectory;
    private final Map<String, String> defaults;

    /**
     * @param shared          the context source made from {@code chthonios.adapter.ldap}
     * @param baseEnvironment the environment properties that context source was made with
     * @param activeDirectory whether the directory is Active Directory when an instance does not say
     * @param defaults        settings that instances leave out, such as {@code user-bases} and {@code group-base}
     */
    public LdapDirectoryFactory(LdapContextSource shared, Map<String, String> baseEnvironment,
                                boolean activeDirectory, Map<String, String> defaults) {
        this.shared = shared;
        this.baseEnvironment = Map.copyOf(baseEnvironment);
        this.activeDirectory = activeDirectory;
        this.defaults = Map.copyOf(defaults);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public DirectorySource create(SourceConfiguration config) {
        Map<String, String> settings = new HashMap<>(defaults);
        config.settings().forEach((key, value) -> {
            if (value != null && !value.isBlank()) {
                settings.put(key, value.trim());
            }
        });
        List<LdapName> users = bases(settings.getOrDefault("user-bases", "")).stream()
                .map(LdapUtils::newLdapName).toList();
        if (users.isEmpty()) {
            throw new IllegalArgumentException("The ldap source '" + config.name() + "' needs user-bases");
        }
        String anchorField = settings.getOrDefault("anchor-field", "objectGUID");
        return new LdapDirectorySource(config.name(), context(anchorField), new LdapDirectorySource.Settings(users,
                name(settings.get("service-base")), name(settings.get("privileged-base")),
                name(settings.get("group-base")), settings.getOrDefault("user-field", "sAMAccountName"),
                anchorField,
                settings.containsKey("active-directory") ? Boolean.parseBoolean(settings.get("active-directory"))
                        : activeDirectory));
    }

    /**
     * Splits a comma separated list of bases. Names have commas too, so a name ends where its domain components
     * {@code dc=} end and the next name starts with anything else.
     */
    static List<String> bases(String list) {
        List<String> bases = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean domain = false;
        for (String part : list.split(",")) {
            boolean isDomain = part.trim().regionMatches(true, 0, "dc=", 0, 3);
            if (domain && !isDomain) {
                bases.add(current.toString().trim());
                current.setLength(0);
            }
            current.append(current.isEmpty() ? "" : ",").append(part);
            domain = isDomain;
        }
        if (!current.toString().isBlank()) {
            bases.add(current.toString().trim());
        }
        return bases;
    }

    private static LdapName name(String base) {
        return base == null || base.isBlank() ? null : LdapUtils.newLdapName(base);
    }

    private LdapContextSource context(String anchorField) {
        Map<String, Object> environment = new HashMap<>(baseEnvironment);
        // JNDI hands back any attribute it does not know to be binary as text, which would mangle an objectGUID.
        environment.put("java.naming.ldap.attributes.binary", anchorField);
        environment.put("com.sun.jndi.ldap.connect.timeout", TIMEOUT_MILLIS);
        environment.put("com.sun.jndi.ldap.read.timeout", TIMEOUT_MILLIS);
        // A referral or continuation reference means entries are elsewhere, so it must not pass as a complete answer.
        environment.put(Context.REFERRAL, "throw");
        LdapContextSource copy = new LdapContextSource();
        copy.setUrls(shared.getUrls());
        copy.setBase(shared.getBaseLdapPathAsString());
        copy.setUserDn(shared.getUserDn());
        copy.setPassword(shared.getPassword());
        copy.setBaseEnvironmentProperties(environment);
        copy.afterPropertiesSet();
        return copy;
    }
}
