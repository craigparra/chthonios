package org.chthonios.iam.conf;

import org.chthonios.iam.service.IamService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

import static org.chthonios.core.conf.Properties.*;

/**
 * <p>Defines a Bean containing the list of known audiences (i.e. applications to which access may be granted) within
 * Chthonios</p>
 *
 * @since 1.0.0
 */
@Configuration
public class IamReferenceData {

    @Value(AUDIENCE_IAM)
    private String iamAudience;
    @Value(AUDIENCE_IAC)
    private String iacAudience;

    /**
     * Exposes the list of known audience URLs (IAM, IAC) as a Spring bean.
     * This list is injected into {@link IamService} and embedded as
     * the {@code aud} claim in every issued token.
     *
     * @return a mutable list of configured audience URL strings
     */
    @Bean
    List<String> audiences() {
        List<String> audiences = new ArrayList<>();

        audiences.add(this.iamAudience);
        audiences.add(this.iacAudience);

        return audiences;
    }
}
