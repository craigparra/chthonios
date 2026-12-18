package org.chthonios.user.spi.link;

import java.net.URI;

/** Authorization-code flow with PKCE that proves the user controls an external account. */
public interface OAuthConnect {
    /** The provider URL to send the browser to. */
    URI authorize(String state, String nonce, String codeChallenge, URI redirect);

    /**
     * Redeems the code and returns the proved external ID.
     *
     * @throws LinkUnavailableException the provider could not be reached or answered unusably
     * @throws IllegalArgumentException the provider refused the code or the proof did not verify
     */
    String exchange(String code, String verifier, String nonce, URI redirect) throws LinkUnavailableException;
}
