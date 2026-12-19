package org.chthonios.user.link;

import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.user.GroupChannel;
import org.chthonios.user.conf.LinkCatalog;
import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.store.GroupLinkRecord;
import org.chthonios.user.store.GroupLinkStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Gives groups delivery channels beyond their mail. A channel is a link instance and the provider's own identifier
 * for it (a chat room, say); the instance must be in the realm's catalog and must offer an address for the target. A
 * group is not anchor-guarded: it must be in the realm's current snapshot to be given a channel, and a stored channel
 * of a group the snapshot lacks is never returned.
 *
 * <p>Errors: a group or instance the realm does not know, or a link that is not stored, is
 * {@link NoSuchElementException}; a target the rules refuse or the instance offers no address for is
 * {@link IllegalArgumentException}; a realm with no snapshot yet is {@link ServiceUnavailableException}. Targets are
 * addresses and are never logged or put in a message.</p>
 */
@Service
public class GroupLinkService {
    private static final Logger LOG = LoggerFactory.getLogger(GroupLinkService.class);

    private final GroupLinkStore store;
    private final LinkCatalog catalog;
    private final DirectoryService directory;
    private final Clock clock;

    /** Creates the service over the group link store. */
    public GroupLinkService(GroupLinkStore store, LinkCatalog catalog, DirectoryService directory,
                            @Qualifier("userClock") Clock clock) {
        this.store = store;
        this.catalog = catalog;
        this.directory = directory;
        this.clock = clock;
    }

    /** Sets the group's channel on the instance, replacing any earlier one. The group keeps the directory's spelling. */
    public GroupLinkRecord assertChannel(String realm, String group, String instance, String target, String actor)
            throws ServiceUnavailableException {
        require(group);
        require(instance);
        require(actor);
        validTarget(target);
        var provider = catalog.instance(realm, instance).orElseThrow(() -> new NoSuchElementException("Unknown link instance"));
        var found = group(snapshot(realm), group);
        if (provider.channel(target).isEmpty()) {
            throw new IllegalArgumentException("Link instance offers no channel for the target");
        }
        return store.put(new GroupLinkRecord(realm, found.name(), instance, target, actor, clock.instant()));
    }

    /** Removes the group's channel on the instance, whether or not the group or instance has since left. */
    public void remove(String realm, String group, String instance, String actor) {
        require(group);
        require(instance);
        require(actor);
        if (!store.remove(realm, group, instance)) throw new NoSuchElementException("No such group link");
    }

    /**
     * The group's channels: its mail first, then each stored channel whose instance is still in the catalog and still
     * gives an address. A provider that throws gives no channel for that link, and a fixed-text warning names only
     * the instance. A group the snapshot lacks has none.
     */
    public List<GroupChannel> channels(String realm, String group) throws ServiceUnavailableException {
        require(group);
        var found = snapshot(realm).groups().values().stream()
                .filter(g -> DirectoryMerger.key(g.name()).equals(DirectoryMerger.key(group))).findFirst();
        var channels = new ArrayList<GroupChannel>();
        if (found.isEmpty()) return channels;
        var name = found.get().name();
        String mail = found.get().mail();
        if (mail != null && !mail.isBlank()) channels.add(new GroupChannel(name, "mail", null, mail));
        for (var link : store.find(realm, name)) {
            catalog.instance(realm, link.instance()).flatMap(provider -> channel(provider, link.target()))
                    .ifPresent(address -> channels.add(
                            new GroupChannel(name, address.transport(), address.providerInstance(), address.target())));
        }
        return channels;
    }

    /** The provider's address for the target; empty, never thrown, when the provider fails. */
    private static Optional<DeliveryAddress> channel(LinkProvider provider, String target) {
        try {
            return provider.channel(target);
        } catch (RuntimeException failed) {
            // The exception's message could quote the target: log the instance alone.
            LOG.warn("Group channel lookup failed at link instance {}", provider.name());
            return Optional.empty();
        }
    }

    private static SourceGroup group(DirectorySnapshot snapshot, String name) {
        return snapshot.groups().values().stream()
                .filter(g -> DirectoryMerger.key(g.name()).equals(DirectoryMerger.key(name))).findFirst()
                .orElseThrow(() -> new NoSuchElementException("Unknown group"));
    }

    private DirectorySnapshot snapshot(String realm) throws ServiceUnavailableException {
        return directory.snapshot(realm).orElseThrow(ServiceUnavailableException::new);
    }

    /** The rules of {@link LinkProvider#canonical}: a target that is not blank, padded, long or a control string. */
    private static void validTarget(String target) {
        if (target == null || target.isBlank() || target.length() > LinkProvider.MAX_EXTERNAL_ID
                || !target.equals(target.strip()) || target.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid channel target");
        }
    }

    private static void require(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing group link value");
    }
}
