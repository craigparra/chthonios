package org.chthonios.iam.realm.user;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * Checks that a stored password or client secret is a real hash in an encoding worth trusting. Plain text must
 * never pass, including text behind an encoding id: Spring's {@code {ldap}} encoder compares plain text, and
 * {@code {bcrypt}hunter2} is plain text that can never sign in. Messages name the property and the owner, never the
 * value.
 *
 * @since 1.0.0
 */
public final class PasswordHashes {

    private static final Pattern ENCODED = Pattern.compile("^\\{([^{}]+)}(.+)$", Pattern.DOTALL);
    private static final Pattern BCRYPT = Pattern.compile("\\$2[aby]\\$\\d\\d\\$[./A-Za-z0-9]{53}");
    private static final Pattern ARGON2 = Pattern.compile(
            "\\$argon2(?:id|i|d)\\$v=\\d+\\$m=\\d+,t=\\d+,p=\\d+\\$[A-Za-z0-9+/]+\\$[A-Za-z0-9+/]+");
    private static final Pattern SCRYPT = Pattern.compile("\\$[0-9a-f]+\\$[A-Za-z0-9+/]+={0,2}\\$[A-Za-z0-9+/]+={0,2}");
    // Salt and hash joined as hex, as Spring writes them.
    private static final Pattern PBKDF2 = Pattern.compile("(?:[0-9a-fA-F]{2}){24,}");

    private static final Map<String, Pattern> SHAPES = Map.of(
            "bcrypt", BCRYPT,
            "argon2", ARGON2,
            "argon2@SpringSecurity_v5_8", ARGON2,
            "scrypt", SCRYPT,
            "scrypt@SpringSecurity_v5_8", SCRYPT,
            "pbkdf2", PBKDF2,
            "pbkdf2@SpringSecurity_v5_8", PBKDF2);

    private static final Logger LOG = LoggerFactory.getLogger(PasswordHashes.class);
    private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    private PasswordHashes() {
    }

    /**
     * @param raw a password or secret of at most 72 bytes in UTF-8, because bcrypt reads no more
     * @return its bcrypt hash, ready to store
     */
    public static String hash(String raw) {
        return ENCODER.encode(raw);
    }

    /**
     * @param property the property holding the value, for the message
     * @param owner    who it belongs to, such as {@code user 'bob'}, for the message
     * @param stored   the value: {@code {id}hash} with bcrypt, argon2, scrypt or pbkdf2
     * @throws IllegalStateException when it is not a hash in one of those encodings
     */
    public static void require(String property, String owner, String stored) {
        if (!isHash(stored)) {
            throw new IllegalStateException(property + ": the value for " + owner + " must be a hash written as "
                    + "{id}hash with bcrypt, argon2, scrypt or pbkdf2; plain text and other encodings are refused");
        }
    }

    /**
     * @param stored a stored password or secret, or null
     * @return true when it is {@code {id}hash} with bcrypt, argon2, scrypt or pbkdf2 in a shape that encoding writes
     */
    public static boolean isHash(String stored) {
        var matcher = stored == null ? null : ENCODED.matcher(stored);
        Pattern shape = matcher != null && matcher.matches() ? SHAPES.get(matcher.group(1)) : null;
        return shape != null && shape.matcher(matcher.group(2)).matches();
    }

    /**
     * Compares a password or secret with a stored hash. Anything that cannot be a match is false rather than an
     * error: a blank or null raw value, a stored value that is not an allowed hash (so {@code {noop}} and
     * {@code {ldap}} values never match), and a hash the encoder cannot read, which the cryptography library may
     * reject with any runtime exception.
     *
     * @param raw    what the caller supplied
     * @param stored the stored value, or null
     * @return true only when the stored value is an allowed hash of {@code raw}
     */
    public static boolean matches(String raw, String stored) {
        return matches(raw, stored, "a stored value");
    }

    /**
     * As {@link #matches(String, String)}, naming the owner in the warning logged when the encoder fails.
     *
     * @param raw    what the caller supplied
     * @param stored the stored value, or null
     * @param owner  who the stored value belongs to, such as {@code user 'bob' in realm 'default'}; never the value
     * @return true only when the stored value is an allowed hash of {@code raw}
     */
    public static boolean matches(String raw, String stored, String owner) {
        if (raw == null || raw.isBlank() || !isHash(stored)) {
            return false;
        }
        try {
            return ENCODER.matches(raw, stored);
        } catch (RuntimeException e) {
            LOG.warn("The hash stored for {} cannot be checked: {}", owner, e.getClass().getSimpleName());
            return false;
        }
    }
}
