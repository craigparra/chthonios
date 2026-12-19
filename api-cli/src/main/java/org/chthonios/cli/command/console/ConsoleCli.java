package org.chthonios.cli.command.console;

import org.chthonios.cli.command.Health;
import org.chthonios.cli.command.Login;
import picocli.CommandLine.Command;
import picocli.CommandLine.HelpCommand;

@Command (
        subcommands = {
        HelpCommand.class,
        Login.class,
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
 footer = "\n@|bold,fg(0;3;5) Chthonios Limited|@",
 description = "Execute @|bold,fg(0;3;5) Chthonios Limited|@ commands from the console.",
 usageHelpWidth = 256,
 usageHelpAutoWidth = false,
 mixinStandardHelpOptions = true
)
/**
 * Root picocli command class for the Chthonios console channel CLI.
 *
 * <p>Aggregates all console-channel sub-commands (login, encrypt, decrypt, digest, ctl)
 *  and configures ANSI colour rendering for terminal output.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class ConsoleCli {
}
