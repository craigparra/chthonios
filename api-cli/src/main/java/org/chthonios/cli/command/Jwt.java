package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.util.List;

/**
 * The {@code jwt} command, with one operation for each in the JWT client.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Command(name = "jwt",
        description = "Issue and verify JSON Web Tokens, and export an issuer's keys.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Jwt {

    private static final String TIME = "an ISO 8601 time, a duration from now such as 1h30m, or epoch milliseconds";

    /** The token operations that a caller can name. */
    public enum Operation { issue, verify, keys }

    @Parameters(index = "0", paramLabel = "OPERATION", description = "one of: ${COMPLETION-CANDIDATES}")
    public Operation operation;

    @Parameters(index = "1", arity = "0..1", paramLabel = "TOKEN", description = "the token to verify")
    public String token;

    @Option(names = {"-i", "--issuer"}, description = "the issuer, which its first use reserves for a while", paramLabel = "issuer")
    public String issuer;

    @Option(names = {"-p", "--passphrase"}, description = "the issuer's passphrase, which its keys come from", paramLabel = "passphrase")
    public String passphrase;

    @Option(names = {"-a", "--algorithm"}, description = "the signing algorithm, HS256 unless given", paramLabel = "algorithm")
    public String algorithm;

    @Option(names = {"-s", "--subject"}, description = "issue: who the token is about", paramLabel = "subject")
    public String subject;

    @Option(names = "--audience", description = "issue: who the token is for. Repeat for several", paramLabel = "audience")
    public List<String> audience;

    @Option(names = "--id", description = "issue: the token's ID", paramLabel = "id")
    public String id;

    @Option(names = "--issued-at", description = "issue: " + TIME, paramLabel = "time")
    public String issuedAt;

    @Option(names = "--expiration", description = "issue: " + TIME + ". Without it the token never expires", paramLabel = "time")
    public String expiration;

    @Option(names = "--not-before", description = "issue: " + TIME, paramLabel = "time")
    public String notBefore;

    @Option(names = "--claims", description = "issue: more claims, as a JSON object", paramLabel = "json")
    public String claims;

    @Option(names = "--claim", description = "issue: one more text claim. Repeat for several", paramLabel = "KEY=VALUE")
    public List<String> claim;

    @Option(names = "--content", description = "issue: text to sign instead of claims. Needs --content-type", paramLabel = "text")
    public String content;

    @Option(names = "--content-type", description = "issue: the content's type, such as text/plain", paramLabel = "type")
    public String contentType;

    @Option(names = "--private", description = "keys: include the private key, or the secret of an HS algorithm")
    public boolean includePrivate;

    /** The file to read the token or content from, or null. Only the terminal can send one. */
    public String file() {
        return null;
    }
}
