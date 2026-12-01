package org.chthonios.jwt.conf;

import org.chthonios.jwt.service.TokenIssuerService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.chthonios.core.conf.Properties.*;

/**
 * Spring {@link Configuration} that registers the reserved JWT token issuers bean.
 *
 * <p>Reads the first reserved issuer name and passphrase from application properties and
 * exposes them as a {@link Map} bean consumed by
 * {@link TokenIssuerService}. Reserved issuers bypass
 * the cache-based passphrase lookup and are validated directly from this in-memory map.</p>
 *
 * @since 1.0.0
 */
@Configuration
public class ReservedTokenIssuerConf {

    @Value(JWT_RESERVED_ISSUER_1_NAME) private String reservedIssuerName1;
    @Value(JWT_RESERVED_ISSUER_1_PASSPHRASE) private String reservedIssuerSecret1;

    /**
     * Creates the {@code reservedTokenIssuers} map bean that pre-registers known issuers.
     *
     * <p>The map is keyed by issuer name and valued by the corresponding passphrase. It is
     * injected into {@link TokenIssuerService} to provide
     * fast, cache-free authentication for reserved issuers.</p>
     *
     * @return a {@link Map} of reserved issuer names to their passphrases
     */
    @Bean()
    public Map<String, String> reservedTokenIssuers (){
        Map<String,String> map = new LinkedHashMap<>();
        map.put(this.reservedIssuerName1,this.reservedIssuerSecret1);
        return map;
    }
}
