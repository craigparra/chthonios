package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.ScopeType;

@Command (name = "control",
        aliases = {"ctl", "iac"},
        version = {"Chthonios Control (Integration as Code) 1.3.1"},
        description = "Apply and manage resources.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = ScopeType.INHERIT,
        hidden = true)

/**
 * Base picocli command for the {@code control} (ctl / iac) command group.
 *
 * <p>Serves as the shared parent for channel-specific control command variants.
 * Sub-commands include {@code apply} (upsert resources) and {@code get} (query resources).
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Ctl {

}
