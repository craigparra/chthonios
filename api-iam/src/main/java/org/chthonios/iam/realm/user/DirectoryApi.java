package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.web.Refusal;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.chthonios.iam.realm.RealmContext;
import org.chthonios.iam.realm.web.Caller;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Lists the users a realm keeps itself, in its configuration file and its database, for the user directory. Users of
 * a directory such as LDAP are left out: the user directory reads the directory itself.
 *
 * @since 1.0.0
 */
@Tag(name = "IAM realms")
@ApiResponse(responseCode = "401", description = "The token is missing, invalid, expired or from another realm", content = @Content(schema = @Schema(implementation = Refusal.class)))
@ApiResponse(responseCode = "403", description = "The token is not for IAM or lacks the scope, or this kind of caller may not do this", content = @Content(schema = @Schema(implementation = Refusal.class)))
@RestController
@RequestMapping(IAM_API_PATH)
public class DirectoryApi {

    /** The path of the endpoint within a realm. */
    public static final String PATH = "/directory";

    private static final String SCOPE = "iam:directory";

    private final String audience;

    /**
     * @param audience IAM's own audience
     */
    public DirectoryApi(@Value(AUDIENCE_IAM) String audience) {
        this.audience = audience;
    }

    /**
     * Needs IAM's audience and {@code iam:directory}.
     *
     * @return the realm's {@code file} and {@code db} users
     */
    @ApiResponse(responseCode = "200", description = "Ok", useReturnTypeSchema = true)
    @Operation(summary = "The users a realm keeps itself", parameters = {
            @Parameter(name = "realm", in = ParameterIn.PATH, required = true, description = "The realm's name")})
    @GetMapping(value = "/realms/{realm}" + PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Entry> directory() {
        Caller.current().require(audience, SCOPE);
        return RealmContext.current().users().listed().stream()
                .map(user -> new Entry(user.username(), user.id(), user.displayName(), user.email(),
                        user.serviceAccount()))
                .toList();
    }

    /**
     * One user.
     *
     * @param subject        the name tokens use for them
     * @param id             what tells them from a later user of the same name
     * @param displayName    the name to show, or null
     * @param email          the email address, or null
     * @param serviceAccount whether they are a service account rather than a person
     */
    public record Entry(String subject, String id, String displayName, String email, boolean serviceAccount) {
    }
}
