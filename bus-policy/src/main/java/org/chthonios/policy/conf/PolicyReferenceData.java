package org.chthonios.policy.conf;

import org.chthonios.policy.bus.PolicyRoutes;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.POLICY_OPERATION_ROLES;
import static org.chthonios.core.conf.Properties.*;

/**
 * Spring configuration class that defines the operation-role mapping for all
 * Policy Gateway audiences.
 * <p>
 * Produces the {@link org.chthonios.core.conf.Components#POLICY_OPERATION_ROLES}
 * bean consumed by {@link PolicyRoutes} to
 * enforce role-based access control per audience and operation.
 *
 * @since 1.0.0
 */
@Configuration
public class PolicyReferenceData {

    @Value(AUDIENCE_IAM)
    private String iamAudience;
    @Value(AUDIENCE_IAC)
    private String iacAudience;

    /**
     * Produces the operation-role map used by the Policy Gateway for authorisation decisions.
     * <p>
     * Each top-level key is an audience identifier; the nested map associates operation names
     * to the list of IAM roles permitted to perform that operation. An empty role list means
     * the operation is open to any authenticated caller.
     *
     * @return the audience → operation → required-roles mapping
     */
    @Bean
    @Qualifier(POLICY_OPERATION_ROLES)
    Map<String, Map<String, List<String>>> operationRoles() {
        Map<String, Map<String, List<String>>> operationRoles = new LinkedHashMap<>();

        List<String> iacRoles = new ArrayList<>();
        List<String> iamRoles = new ArrayList<>();

        Map<String, List<String>> iacOperations = new LinkedHashMap<>();
        Map<String, List<String>> iamOperations = new LinkedHashMap<>();

        iacOperations.put(POLICY_OPERATION_NOOP, iacRoles);
        iamOperations.put(IAM_OPERATION_VERIFY, iamRoles);
        iamOperations.put(IAM_OPERATION_ISSUE, iamRoles);
        iamOperations.put(IAM_OPERATION_REVOKE, iamRoles);
        iamOperations.put(IAM_OPERATION_TOKENS, iamRoles);

        operationRoles.put(this.iacAudience, iacOperations);
        operationRoles.put(this.iamAudience, iamOperations);

        return operationRoles;
    }

}
