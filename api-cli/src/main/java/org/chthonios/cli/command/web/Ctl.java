package org.chthonios.cli.command.web;

import org.chthonios.cli.command.web.ctl.Get;
import picocli.CommandLine;
import picocli.CommandLine.Command;

@Command (
        subcommands = {
        CommandLine.HelpCommand.class,
        Get.class,
        },
        name = "control",
        aliases = {"ctl", "iac"},
        version = {"Chthonios Control (Integration as Code) 1.3.1"},
        description = "Apply and manage resources.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = CommandLine.ScopeType.INHERIT,
        hidden = true)

/**
 * Web-channel variant of the {@code control} (ctl) command.
 *
 * <p>Extends the base {@link org.chthonios.cli.command.Ctl} exposing
 * only the {@code get} sub-command for read-only resource queries from the web channel.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Ctl extends org.chthonios.cli.command.Ctl {
}
