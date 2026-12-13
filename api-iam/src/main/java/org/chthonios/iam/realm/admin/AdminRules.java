package org.chthonios.iam.realm.admin;

import org.chthonios.iam.realm.oauth.OAuthErrors;
import org.chthonios.iam.realm.user.FileSource;
import org.chthonios.iam.realm.user.GroupService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * What names and values an administrator may store. Each refusal is an {@code invalid_request}. What passes fits its
 * column, so the database can refuse it only by failing.
 *
 * @since 1.0.0
 */
final class AdminRules {

    private static final int MAX_NAME = 256;
    private static final int MAX_AUDIENCE = 512;
    private static final int MAX_PASSWORD_BYTES = 72;
    // A colon would make a user look like a client, or a group like a system group. Spring's firewall refuses the
    // others in a path, whether encoded or not, so an entry with one could never be read or deleted.
    private static final Pattern NOT_IN_NAMES = Pattern.compile("[:/\\\\;%\\x{2028}\\x{2029}]");
    // RFC 6749, section 3.3.
    private static final Pattern SCOPE = Pattern.compile("[\\x21\\x23-\\x5B\\x5D-\\x7E]{1,256}");

    private AdminRules() {
    }

    /**
     * @param name the name of a user or group
     */
    static void requireName(String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME || key(name).length() > MAX_NAME) {
            throw invalid("A name needs 1 to 256 characters, also when it is written in lower case.");
        }
        if (!isClean(name) || name.codePoints().anyMatch(c -> Character.getType(c) == Character.FORMAT)) {
            throw invalid("A name may not contain control characters or invisible characters.");
        }
        if (NOT_IN_NAMES.matcher(name).find()) {
            throw invalid("A name may not contain any of : / \\ ; % or a line separator.");
        }
        if (isSpace(name.codePointAt(0)) || isSpace(name.codePointBefore(name.length()))) {
            throw invalid("A name may not begin or end with a space of any kind.");
        }
        if (name.equals(".") || name.equals("..")) {
            throw invalid("A name may not be . or ..");
        }
    }

    /**
     * @param clientId the ID of a client
     */
    static void requireClientId(String clientId) {
        requireName(clientId);
        if (!FileSource.isClientId(clientId)) {
            throw invalid("A client ID may contain only printable ASCII characters.");
        }
    }

    /**
     * @param name the name of a group that is granted something, which may be the group of every user
     */
    static void requireGrantedGroup(String name) {
        if (!GroupService.AUTHENTICATED.equals(name)) {
            requireName(name);
        }
    }

    /**
     * @param members names of users, none of them twice whatever the capitals
     */
    static void requireMembers(List<String> members) {
        requireEach(members, AdminRules::requireName);
        requireNoRepeats(members.stream().map(AdminRules::key).toList());
    }

    /**
     * @param audience an audience
     */
    static void requireAudience(String audience) {
        requireText(audience, MAX_AUDIENCE);
    }

    /**
     * @param audiences audiences, none of them twice
     */
    static void requireAudiences(List<String> audiences) {
        requireEach(audiences, AdminRules::requireAudience);
        requireNoRepeats(audiences);
    }

    /**
     * @param scopes scopes, none of them twice
     */
    static void requireScopes(List<String> scopes) {
        requireEach(scopes, scope -> {
            if (scope == null || !SCOPE.matcher(scope).matches()) {
                throw invalid();
            }
        });
        requireNoRepeats(scopes);
    }

    /**
     * @param text a display name or email address, or null
     */
    static void requireTextOrNull(String text) {
        if (text != null) {
            requireText(text, MAX_NAME);
        }
    }

    /**
     * @param password a new password, or null
     */
    static void requirePasswordOrNull(String password) {
        // Bcrypt ignores what comes after 72 bytes, and takes a password repeated after a NUL for the password itself.
        if (password != null && (password.isBlank() || !isClean(password)
                || password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES)) {
            throw invalid();
        }
    }

    /**
     * @param username a user's name
     * @return what the database finds the user by
     */
    static String key(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    /**
     * @return the refusal of a value that cannot be stored
     */
    static OAuth2AuthenticationException invalid() {
        return OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
    }

    private static OAuth2AuthenticationException invalid(String description) {
        return OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST, description);
    }

    // Neither of these covers all: the first leaves out tabs, the second no-break spaces.
    private static boolean isSpace(int c) {
        return Character.isSpaceChar(c) || Character.isWhitespace(c);
    }

    private static void requireEach(List<String> values, Consumer<String> rule) {
        if (values == null) {
            throw invalid();
        }
        values.forEach(rule);
    }

    private static void requireNoRepeats(List<String> values) {
        if (new HashSet<>(values).size() < values.size()) {
            throw invalid();
        }
    }

    private static void requireText(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !isClean(value)) {
            throw invalid();
        }
    }

    // PostgreSQL cannot store a NUL, and half of a surrogate pair cannot be written as JSON.
    private static boolean isClean(String value) {
        return value.codePoints().noneMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.SURROGATE);
    }
}
