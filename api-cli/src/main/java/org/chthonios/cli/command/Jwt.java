package org.chthonios.cli.command;

import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Picocli command for the {@code jwt} (JSON Web Token) command.
 *
 * <p>Supports issuing, verifying, and exporting key pairs for JWTs.
 * Exclusive argument groups ({@code --issue}, {@code --verify}, {@code --keys}) control the operation mode.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Command (name = "jwt",  version = {"Chthonios JSON Web Tokens (jwt) 1.1.5"}, description = "Issue and verify JSON web tokens.", sortOptions = false, usageHelpWidth = 256, usageHelpAutoWidth = false)
public class Jwt {

    @Option(names = { "-h", "--help" }, usageHelp = true, description = "display a help message")
    public boolean helpRequested = false;

    @Option(names = {"-V", "--version"}, versionHelp = true, description = "display version info")
    boolean versionRequested;

    @ArgGroup(exclusive = true, multiplicity = "0..1")
    public Exclusive exclusive;
    public static class Exclusive {

        @ArgGroup(exclusive = false)
        Issue issue;

        static class Issue {
            @Option(names = {"-i", "--issue"}, description = "issue a JSON Web Token", required = false)
            public boolean flagged;
        }

        @ArgGroup(exclusive = false)
        Verify verify;

        static class Verify {
            @Option(names = {"-v", "--verify"}, description = "verify a JSON Web Token is valid", required = false)
            public boolean flagged;
        }

        @ArgGroup(exclusive = false)
        Keys keys;

        static class Keys {
            @Option(names = {"-k", "--keys"}, description = "export the key pair for an issuer", required = false)
            public boolean fallged;
        }

    }
}
