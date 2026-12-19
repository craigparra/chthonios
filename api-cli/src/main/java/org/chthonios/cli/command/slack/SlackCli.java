package org.chthonios.cli.command.slack;

import org.chthonios.cli.command.Algorithms;
import org.chthonios.cli.command.Cache;
import org.chthonios.cli.command.Datastore;
import org.chthonios.cli.command.Health;
import org.chthonios.cli.command.Jwt;
import org.chthonios.cli.command.Versions;
import picocli.CommandLine.Command;
import picocli.CommandLine.HelpCommand;

@Command (
        subcommands = {
        HelpCommand.class,
        Encrypt.class,
        Decrypt.class,
        Digest.class,
        Algorithms.class,
        Cache.class,
        Datastore.class,
        Jwt.class,
        Health.class,
        Versions.class,
        Ctl.class
        },
 name = "ctl",
 footer = "Chthonios",
 description = "Execute Chthonios commands from Slack.",
 usageHelpWidth = 256,
 usageHelpAutoWidth = false,
 mixinStandardHelpOptions = true
)
/**
 * Root picocli command class for the Chthonios Slack channel CLI.
 *
 * <p>Aggregates all Slack-channel sub-commands (encrypt, decrypt, digest, ctl)
 *  and configures Mrkdwn formatting for Slack output.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class SlackCli {
}
