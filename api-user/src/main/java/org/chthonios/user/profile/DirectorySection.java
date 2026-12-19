package org.chthonios.user.profile;

import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.spi.SourcePrincipal;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** The shipped {@code directory} section: ok while the realm's snapshot is fresh, unknown once it is stale. */
@Component
public class DirectorySection implements ProfileSection {
    public static final String NAME = "directory";

    private final DirectoryService directory;

    /** Creates the profile section that comes from the directory. */
    public DirectorySection(DirectoryService directory) {
        this.directory = directory;
    }

    @Override public String name() { return NAME; }

    @Override public boolean applies(SourcePrincipal principal) { return true; }

    @Override public JsonNode load(String realm, SourcePrincipal principal, Viewer viewer) {
        var snapshot = directory.snapshot(realm).orElseThrow(() -> new Unknown("stale"));
        if (directory.stale(realm)) throw new Unknown("stale");
        return JsonNodeFactory.instance.objectNode().put("snapshotAt", snapshot.takenAt().toString());
    }
}
