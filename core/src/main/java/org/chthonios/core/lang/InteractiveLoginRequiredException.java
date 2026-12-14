package org.chthonios.core.lang;

/**
 * An anonymous request matched a rule that a signed-in user could satisfy.
 * The HTTP caller must separately determine whether interactive navigation is appropriate.
 *
 * @since 1.0.0
 */
public final class InteractiveLoginRequiredException extends InvalidCredentialException {

    /** Generic response for both local and remote denials. */
    public static final String MESSAGE = "No credentials provided.";

    /** Keeps the ordinary missing-credential message for noninteractive callers. */
    public InteractiveLoginRequiredException() {
        super(MESSAGE);
    }
}
