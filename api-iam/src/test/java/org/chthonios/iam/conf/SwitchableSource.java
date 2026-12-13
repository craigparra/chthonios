package org.chthonios.iam.conf;

import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.chthonios.iam.realm.user.UserSource;
import org.chthonios.iam.realm.user.UserSourceFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * A source named {@code switchable} for tests of a directory that goes away. It holds {@code dora} / {@code dorapass}
 * in {@code DG-Users}, and while {@link #available(boolean) unavailable} every call throws
 * {@link SourceUnavailableException}. Clear the group cache before a test that needs to see the failure.
 */
@Component
@Profile("realms")
public class SwitchableSource implements UserSource, UserSourceFactory {

    private volatile boolean available = true;
    private volatile boolean known = true;
    private volatile RuntimeException fault;

    /**
     * @param available false to make every call fail, true to make them work again
     */
    public void available(boolean available) {
        this.available = available;
    }

    /**
     * @param known false to make dora leave, true to bring her back
     */
    public void known(boolean known) {
        this.known = known;
    }

    /**
     * @param fault thrown by every call as if the source had a bug, or null to make them work again
     */
    public void fault(RuntimeException fault) {
        this.fault = fault;
    }

    @Override
    public String name() {
        return "switchable";
    }

    @Override
    public UserSource create(String realm) {
        return this;
    }

    @Override
    public Optional<RealmUser> find(String username) {
        check();
        return known && "dora".equals(username == null ? null : username.toLowerCase(Locale.ROOT))
                ? Optional.of(new RealmUser("dora", name(), false, "Dora", "dora@example.org"))
                : Optional.empty();
    }

    @Override
    public boolean passwordMatches(RealmUser user, String password) {
        check();
        return "dorapass".equals(password);
    }

    @Override
    public Set<String> groups(RealmUser user) {
        check();
        return Set.of("DG-Users");
    }

    private void check() {
        if (fault != null) {
            throw fault;
        }
        if (!available) {
            throw new SourceUnavailableException("The switchable source is switched off");
        }
    }
}
