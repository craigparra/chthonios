package org.chthonios.cli.bus;

import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.cli.command.Jwt.Operation;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.jwt.sdk.Jwt;
import org.springframework.stereotype.Component;
import picocli.CommandLine;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Runs the {@code jwt} command through the {@link Jwt} client.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class JwtCliProcessor extends AbstractCliProcessor {

    private static final Set<String> CLAIMS = Set.of("--subject", "--audience", "--id", "--issued-at", "--expiration",
            "--not-before", "--claims", "--claim");

    private final Jwt jwt;

    JwtCliProcessor(Jwt jwt) {
        this.jwt = jwt;
    }

    /** Issues or verifies a token, or exports an issuer's keys. */
    protected Object execute(CommandLine.ParseResult parsed, org.chthonios.cli.command.Jwt command, Object content,
                             Exchange exchange, String channel) throws Exception {
        if (command.operation != Operation.verify && command.token != null) {
            throw new BadRequestException(command.operation + " takes no token.");
        }
        return formatResult(channel, switch (command.operation) {
            case issue -> issue(parsed, command, content);
            case verify -> {
                checkOptions(parsed, "verify", Set.of("--issuer", "--passphrase", "--algorithm", "--file"));
                String token = StringUtils.strip(input(command.token, command.file(), content));
                if (StringUtils.isEmpty(token)) throw new BadRequestException("Give the token to verify.");
                try {
                    yield jwt.verify(command.issuer, command.passphrase, command.algorithm, token).getBody();
                } catch (RemoteException invalid) {
                    // Off the terminal, a bad token is the answer rather than a failed request.
                    if ("console".equalsIgnoreCase(channel)
                            || !invalid.getRemoteExceptionName().startsWith("io.jsonwebtoken.")) throw invalid;
                    yield "Not valid: " + invalid.getMessage();
                }
            }
            case keys -> {
                checkOptions(parsed, "keys", Set.of("--issuer", "--passphrase", "--algorithm", "--private"));
                yield jwt.keys(command.issuer, command.passphrase, command.algorithm, command.includePrivate).getBody();
            }
        });
    }

    private String issue(CommandLine.ParseResult parsed, org.chthonios.cli.command.Jwt command, Object file) throws Exception {
        String content = input(command.content, command.file(), file);
        if ((content == null) != StringUtils.isBlank(command.contentType)) {
            throw new BadRequestException("Use --content (or a file) and --content-type together.");
        }
        if (content != null) {
            // The service signs the content alone and would ignore any claims.
            checkOptions(parsed, "A token with --content", Set.of("--issuer", "--passphrase", "--algorithm", "--content",
                    "--content-type", "--file"));
            return jwt.issue(command.issuer, command.passphrase, command.algorithm, content, command.contentType,
                    null, null, null, null, null, null, null).getBody();
        }
        var used = new java.util.HashSet<>(CLAIMS);
        used.addAll(Set.of("--issuer", "--passphrase", "--algorithm"));
        checkOptions(parsed, "issue", used);
        return jwt.issue(command.issuer, command.passphrase, command.algorithm, null, null, command.subject,
                command.audience == null ? null : toJSON(command.audience), command.id,
                time("--issued-at", command.issuedAt, false), time("--expiration", command.expiration, false),
                time("--not-before", command.notBefore, false), claims(command)).getBody();
    }

    private String claims(org.chthonios.cli.command.Jwt command) throws Exception {
        if (command.claims == null && command.claim == null) return null;
        Map<String, Object> claims = new LinkedHashMap<>();
        if (command.claims != null) {
            Map<String, Object> given;
            try {
                given = objectMapper.readValue(command.claims, new TypeReference<>() {});
            } catch (JacksonException invalid) {
                given = null;
            }
            // The parser's own message quotes the input.
            if (given == null) throw new BadRequestException("--claims must be a JSON object.");
            claims.putAll(given);
        }
        if (command.claim != null) claims.putAll(pairs(command.claim));
        return toJSON(claims);
    }
}
