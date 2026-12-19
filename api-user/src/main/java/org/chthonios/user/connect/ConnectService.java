package org.chthonios.user.connect;

import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.user.conf.LinkCatalog;
import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.link.LinkService;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.chthonios.user.spi.link.OAuthConnect;
import org.chthonios.user.store.LinkConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import static org.chthonios.core.conf.Properties.BASE_URL;

/**
 * Connects a signed-in person's external account through the instance's OAuth flow. The flow is bound to the person
 * who started it and to the browser they started it in; the callback links the account to that person, whatever the
 * callback request says.
 *
 * <p>The browser-facing root is {@code chthonios.service.user.base-url}, or {@code chthonios.base-url} followed by
 * {@code /user}. It must be HTTPS, or HTTP on a loopback host, and its path must be exactly {@code /user}, where the
 * gateway serves these pages. Without one, connecting is unavailable. The redirect URI of an instance in a realm is {@code <root>/connect/<realm>/<instance>/callback}.</p>
 */
@Service
public class ConnectService {
    /** Fixed text only: never a state, code, ID, token or provider message. */
    private static final Logger LOG = LoggerFactory.getLogger(ConnectService.class);
    private static final String CODE = "[A-Za-z0-9._~+/=-]{1,2048}";

    /** How a callback ended, with the page status and its one word. */
    public enum Outcome {
        LINKED(200, "Linked"), EXPIRED(400, "Expired"), REFUSED(400, "Failed"), CONFLICT(409, "Failed"),
        UNAVAILABLE(503, "Failed");

        private final int status;
        private final String word;

        Outcome(int status, String word) {
            this.status = status;
            this.word = word;
        }

        /** Returns the HTTP status of the failure. */
        public int status() { return status; }

        /** Returns the word that identifies the failure to the user. */
        public String word() { return word; }
    }

    /** The browser's current application session. */
    @FunctionalInterface
    public interface Session {
        /**
         * @return the subject the browser is signed in as in the realm, or empty when it has no session there
         * @throws ServiceUnavailableException IAM could not answer
         */
        Optional<String> subject(String realm) throws ServiceUnavailableException;
    }

    /** Where to send the browser, and the binding cookie to give it first. */
    public record Started(URI authorization, String binding) {
        @Override public String toString() { return "Started"; }
    }

    private final ConnectStates states;
    private final LinkService links;
    private final LinkCatalog catalog;
    private final URI root;

    /** Creates the service. The browser returns to an address under the user service's base URL. */
    public ConnectService(ConnectStates states, LinkService links, LinkCatalog catalog,
                          @Value("${chthonios.service.user.base-url:}") String root, @Value(BASE_URL) String base) {
        this.states = states;
        this.links = links;
        this.catalog = catalog;
        String chosen = !root.isBlank() ? root.strip()
                : base.isBlank() ? "" : base.strip().replaceAll("/+$", "") + "/user";
        this.root = chosen.isEmpty() ? null : root(chosen);
    }

    private static URI root(String value) {
        var uri = URI.create(value.replaceAll("/+$", ""));
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean secure = "https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme()) && Set.of("localhost", "127.0.0.1", "[::1]").contains(host);
        // The gateway serves the connect and sign-in pages at /user/..., so the root's path is exactly /user.
        if (!secure || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !"/user".equals(uri.getRawPath())) {
            throw new IllegalArgumentException(
                    "The user gateway's base URL must be HTTPS or loopback HTTP, have the path /user and no query");
        }
        return uri;
    }

    /** Whether the browser-facing root is configured. */
    public boolean enabled() {
        return root != null;
    }

    /** Whether the realm offers an OAuth connect through the instance. */
    public boolean offers(String realm, String instance) {
        try {
            return oauth(realm, instance).isPresent();
        } catch (IllegalArgumentException unknownRealm) {
            return false;
        }
    }

    /**
     * Records a flow for the subject, as the directory knows them now, bound to a fresh browser cookie.
     *
     * @throws NoSuchElementException the subject or instance is unknown in the realm
     * @throws ServiceUnavailableException the realm's directory is not loaded
     */
    public Started start(String realm, String subject, String instance) throws ServiceUnavailableException {
        var oauth = oauth(realm, instance).orElseThrow(() -> new NoSuchElementException("No OAuth connect"));
        String anchor = links.anchor(realm, subject);
        String binding = ConnectStates.random();
        var issued = states.issue(realm, subject, anchor, instance, binding);
        return new Started(oauth.authorize(issued.state(), issued.nonce(), challenge(issued.verifier()),
                redirect(realm, instance)), binding);
    }

    /**
     * Finishes a flow, {@link Outcome#EXPIRED} when the state is not a live flow this browser started for the realm
     * and instance. Otherwise it spends the state, checks that this browser is still signed in as the person who started the
     * flow, redeems the code, and links the proved account to that person, provided their anchor has not changed.
     * The state must have been issued for the callback's realm and instance.
     */
    public Outcome finish(String realm, String instance, String state, String code, String binding, Session session) {
        var pending = states.take(state, realm, instance, binding);
        if (pending.isEmpty()) return Outcome.EXPIRED;
        var flow = pending.get();
        try {
            // A shared browser may have changed hands since the flow started.
            var current = session.subject(flow.realm());
            if (current.isEmpty() || !DirectoryMerger.key(current.get()).equals(DirectoryMerger.key(flow.subject()))) {
                return Outcome.REFUSED;
            }
        } catch (ServiceUnavailableException unavailable) {
            LOG.warn("Connect callback could not check the session");
            return Outcome.UNAVAILABLE;
        }
        if (code == null || !code.matches(CODE)) return Outcome.REFUSED;
        Optional<OAuthConnect> oauth;
        try {
            oauth = oauth(flow.realm(), instance);
        } catch (IllegalArgumentException realmRemoved) {
            return Outcome.REFUSED;
        }
        if (oauth.isEmpty()) return Outcome.REFUSED;
        String externalId;
        try {
            externalId = oauth.get().exchange(code, flow.verifier(), flow.nonce(), redirect(flow.realm(), instance));
        } catch (LinkUnavailableException unavailable) {
            LOG.warn("Connect callback could not redeem the code");
            return Outcome.UNAVAILABLE;
        } catch (IllegalArgumentException refused) {
            return Outcome.REFUSED;
        }
        try {
            if (!links.anchor(flow.realm(), flow.subject()).equals(flow.anchor())) return Outcome.CONFLICT;
            links.linkOAuth(flow.realm(), flow.subject(), flow.anchor(), instance, externalId);
            return Outcome.LINKED;
        } catch (ServiceUnavailableException unavailable) {
            LOG.warn("Connect callback could not read the directory");
            return Outcome.UNAVAILABLE;
        } catch (LinkConflictException | NoSuchElementException | IllegalArgumentException changed) {
            // Another person holds the account, or the person changed or left after the code was redeemed.
            return Outcome.CONFLICT;
        }
    }

    /**
     * Spends the state of a flow the provider ended with an error. {@link Outcome#EXPIRED} when the state was not a
     * flow this browser started for the realm and instance, as {@link #finish} answers.
     */
    public Outcome abandon(String realm, String instance, String state, String binding) {
        return states.take(state, realm, instance, binding).isPresent() ? Outcome.REFUSED : Outcome.EXPIRED;
    }

    private Optional<OAuthConnect> oauth(String realm, String instance) {
        return catalog.instance(realm, instance).filter(provider -> provider.methods().contains(LinkMethod.OAUTH))
                .flatMap(provider -> provider.oauth());
    }

    private URI redirect(String realm, String instance) {
        if (root == null) throw new IllegalStateException("Connecting is not configured");
        return URI.create(root + "/connect/" + realm + "/" + instance + "/callback");
    }

    private static String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
