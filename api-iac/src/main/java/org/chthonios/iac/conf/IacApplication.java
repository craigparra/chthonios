package org.chthonios.iac.conf;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_APPLICATION_ID;

/**
 * The logical IAC application served by this replica.
 *
 * @param id the application ID shared by replicas and registered with IAM
 * @since 1.0.0
 */
@Component("iacApplicationIdentity")
public record IacApplication(@Value(IAC_APPLICATION_ID) String id) {
}
