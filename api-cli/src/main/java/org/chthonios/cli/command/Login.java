package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Picocli command for the {@code login} command.
 *
 * <p>Provides device authorization through the selected realm,
 * with an optional {@code --remember-me} flag for extended session tokens.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Command (name = "login", description = "Approve a device code in your browser. Run chth logout to revoke access.", usageHelpWidth = 256, usageHelpAutoWidth = false)
public class Login {


    @Option(names = { "-h", "--help" }, usageHelp = true, description = "display a help message")
    private boolean helpRequested = false;

    @Option(names = "--context", description = "use the named target for this login")
    String context;

    @Option(names = "--file-store", description = "store credentials in a private plaintext file instead of the system credential store")
    boolean fileStore;

    @Option(names = {"-r","--remember-me"}, description = "remember me allows a rolling 3 day session token, for 7 days", required = false)
    boolean rememberMe = false;

}
