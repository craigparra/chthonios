package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Picocli command for the {@code login} command.
 *
 * <p>Provides interactive authentication with username and password,
 * with an optional {@code --remember-me} flag for extended session tokens.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Command (name = "login", description = "Interactive login with your username and password.", usageHelpWidth = 256, usageHelpAutoWidth = false)
public class Login {


    @Option(names = { "-h", "--help" }, usageHelp = true, description = "display a help message")
    private boolean helpRequested = false;

    @Option(names = {"-r","--remember-me"}, description = "remember me allows a rolling 3 day session token, for 7 days", required = false)
    boolean rememberMe = false;

}
