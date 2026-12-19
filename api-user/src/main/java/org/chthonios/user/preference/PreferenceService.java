package org.chthonios.user.preference;

import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.user.ChannelChoice;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.link.ReuseGuard;
import org.chthonios.user.store.PreferenceStore;
import org.chthonios.user.store.VersionConflictException;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashSet;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads and writes a person's notification preferences. A person must be in the realm's current snapshot to have any;
 * the stored document belongs to the snapshot's source-qualified anchor, so a name reused by someone else reads as
 * defaults at version 0 and the new person's first write, at version 0, replaces the old document. Versions never
 * repeat for a subject: a reset empties the document at the next version.
 *
 * <p>Errors: a write or reset for a subject the realm does not know is {@link NoSuchElementException}; a document the
 * rules refuse is {@link IllegalArgumentException} with a fixed message; a stale version is
 * {@link VersionConflictException}; a realm with no snapshot yet is {@link ServiceUnavailableException}. Documents,
 * anchors and subjects are never logged or put in a message.</p>
 */
@Service
public class PreferenceService {
    static final int MAX_TYPES = 64;
    static final int MAX_CHANNELS = 8;
    private static final String NAME = "[a-z][a-z0-9-]{0,62}";
    private static final Pattern NAME_PATTERN = Pattern.compile(NAME);
    private static final Pattern TYPE_PATTERN = Pattern.compile(NAME + "/(" + NAME + "|\\*)");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, TypePreference>> TYPES = new TypeReference<>() {};

    private final PreferenceStore store;
    private final DirectoryService directory;

    /** Creates the service over the preference store. */
    public PreferenceService(PreferenceStore store, DirectoryService directory) {
        this.store = store;
        this.directory = directory;
    }

    /**
     * The stored preferences, or version 0 and none when there are none, the subject is unknown, or the anchor
     * differs. A reset document reads as none at its own version.
     */
    public UserPreferences read(String realm, String subject) throws ServiceUnavailableException {
        var anchor = anchor(realm, subject);
        if (anchor.isEmpty()) return new UserPreferences(Map.of(), 0);
        return store.read(realm, subject).filter(stored -> stored.anchor().equals(anchor.get()))
                .map(stored -> new UserPreferences(
                        JSON.treeToValue(stored.document().path("types"), TYPES), stored.version()))
                .orElseGet(() -> new UserPreferences(Map.of(), 0));
    }

    /** Stores the preferences if {@code version} is the stored one (0 for none) and returns them with the new version. */
    public UserPreferences write(String realm, String subject, long version, UserPreferences preferences)
            throws ServiceUnavailableException {
        validate(preferences);
        var anchor = anchor(realm, subject).orElseThrow(() -> new NoSuchElementException("Unknown directory subject"));
        var document = JSON.createObjectNode();
        document.set("types", JSON.valueToTree(preferences.types()));
        long stored = store.write(realm, subject, anchor, version, document);
        return new UserPreferences(preferences.types(), stored);
    }

    /**
     * Returns the subject to the defaults and returns them with their version: the stored document is emptied at the
     * next version, so no version is ever reused; with nothing stored, the defaults stay at version 0.
     */
    public UserPreferences reset(String realm, String subject) throws ServiceUnavailableException {
        var anchor = anchor(realm, subject).orElseThrow(() -> new NoSuchElementException("Unknown directory subject"));
        var empty = JSON.createObjectNode();
        empty.set("types", JSON.createObjectNode());
        return new UserPreferences(Map.of(), store.reset(realm, subject, anchor, empty));
    }

    /** The preference for the type: the exact type if the person set one, else the service's wildcard. */
    public Optional<TypePreference> forType(UserPreferences preferences, String type) {
        var exact = preferences.types().get(type);
        if (exact != null) return Optional.of(exact);
        int slash = type.indexOf('/');
        return slash < 0 ? Optional.empty() : Optional.ofNullable(preferences.types().get(type.substring(0, slash) + "/*"));
    }

    private Optional<String> anchor(String realm, String subject) throws ServiceUnavailableException {
        if (subject == null || subject.isBlank()) throw new IllegalArgumentException("Missing subject");
        var snapshot = directory.snapshot(realm);
        if (snapshot.isEmpty()) throw new ServiceUnavailableException();
        return ReuseGuard.anchor(snapshot.get(), subject);
    }

    private static void validate(UserPreferences preferences) {
        if (preferences == null) throw new IllegalArgumentException("Missing preferences");
        if (preferences.types().size() > MAX_TYPES) throw new IllegalArgumentException("Too many notification types");
        preferences.types().forEach((type, preference) -> {
            if (type == null || !TYPE_PATTERN.matcher(type).matches()) {
                throw new IllegalArgumentException("Invalid notification type");
            }
            if (preference == null) throw new IllegalArgumentException("Missing type preference");
            if (preference.channels().size() > MAX_CHANNELS) throw new IllegalArgumentException("Too many channels");
            var seen = new HashSet<ChannelChoice>();
            for (var channel : preference.channels()) {
                if (channel == null || channel.transport() == null
                        || !NAME_PATTERN.matcher(channel.transport()).matches()) {
                    throw new IllegalArgumentException("Invalid transport name");
                }
                if (channel.provider() != null && !NAME_PATTERN.matcher(channel.provider()).matches()) {
                    throw new IllegalArgumentException("Invalid provider name");
                }
                if (!seen.add(channel)) throw new IllegalArgumentException("Duplicate channel");
            }
        });
    }
}
