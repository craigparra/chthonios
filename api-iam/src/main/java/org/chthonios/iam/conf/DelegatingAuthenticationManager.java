package org.chthonios.iam.conf;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;

import static org.chthonios.core.conf.Components.*;

/**
 * <p>An {@link org.springframework.security.authentication.AuthenticationManager} implementation that checks base,
 * privileged and service-account LDAP userbases, sequentially.</p>
 *
 * @since 1.0.0
 */
@Service
@Primary
public class DelegatingAuthenticationManager implements AuthenticationManager {

    @Autowired
    @Qualifier(IAM_LDAP_AUTH_MANAGER)
    AuthenticationManager authenticationManager;

    @Autowired
    @Qualifier(IAM_LDAP_AUTH_MANAGER_PRIV)
    AuthenticationManager authenticationManagerPrivileged;

    @Autowired
    @Qualifier(IAM_LDAP_AUTH_MANAGER_SVC)
    AuthenticationManager authenticationManagerServiceAccounts;

    /**
     * Attempts to authenticate the supplied token by delegating sequentially to the base-user,
     * privileged-user, and service-account LDAP authentication managers.  Returns on the first
     * successful authentication; throws only when all three managers fail.
     *
     * @param authentication the authentication request (typically a
     *                       {@link org.springframework.security.authentication.UsernamePasswordAuthenticationToken})
     * @return the populated {@link Authentication} object on success
     * @throws AuthenticationException if all three LDAP userbases reject the credentials
     */
    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        Authentication auth;
        try {
            auth = authenticationManager.authenticate(authentication);
            if (!auth.isAuthenticated()) {
                try {
                    auth = authenticationManagerPrivileged.authenticate(authentication);
                    if (!auth.isAuthenticated()) {
                        auth = authenticationManagerServiceAccounts.authenticate(authentication);
                    }
                } catch (AuthenticationException e) {
                    auth = authenticationManagerServiceAccounts.authenticate(authentication);
                }
            }
            return auth;
        } catch (AuthenticationException e) {
            try {
                auth = authenticationManagerPrivileged.authenticate(authentication);
                if (!auth.isAuthenticated()) {
                    auth = authenticationManagerServiceAccounts.authenticate(authentication);
                }
            } catch (AuthenticationException e2) {
                auth = authenticationManagerServiceAccounts.authenticate(authentication);
            }

            return auth;
        }
    }
}
