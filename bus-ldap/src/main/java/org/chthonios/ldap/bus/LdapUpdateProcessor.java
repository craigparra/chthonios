package org.chthonios.ldap.bus;


import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.bus.AbstractProcessor;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.stereotype.Component;

import javax.naming.directory.BasicAttribute;
import javax.naming.directory.DirContext;
import javax.naming.directory.ModificationItem;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Components.LDAP_UPDATE_PROCESSOR;
import static org.chthonios.core.bus.Headers.*;

/**
 * <p>Processors definition for update operations.</p>
 * @since 1.0.0
 */

@Component(value = LDAP_UPDATE_PROCESSOR)
public class LdapUpdateProcessor extends AbstractProcessor implements Processor {

    Logger logger = LoggerFactory.getLogger(LdapUpdateProcessor.class);

    @Autowired
    private LdapTemplate ldapTemplate;

    @Autowired
    ObjectMapper objectMapper;

    /**
     * Processes an LDAP attribute modification request by reading the target DN,
     * modification action, and attribute map from the Camel exchange, then applying
     * the changes to the LDAP directory via {@link org.springframework.ldap.core.LdapTemplate}.
     *
     * @param exchange the Camel exchange carrying the modification request
     * @throws Exception if the object DN, modification action, or attributes are missing, invalid,
     *                   or the LDAP operation fails
     */
    @Override
    public void process(Exchange exchange) throws Exception {

        // Extract the object DN from the header
        String objectDn = exchange.getMessage().getHeader(LDAP_OBJECT_DN, String.class);
        if (objectDn == null || objectDn.trim().isEmpty()) {
            throw new IllegalArgumentException("Object DN is missing or empty in header "+LDAP_OBJECT_DN);
        }


        // Get the modification action from header (ADD, REMOVE)
        String modificationAction = exchange.getMessage().getHeader(LDAP_MODIFICATION_ACTION, String.class);
        if (modificationAction == null || modificationAction.trim().isEmpty()) {
            throw new IllegalArgumentException("ModificationAction is missing or empty in header "+LDAP_MODIFICATION_ACTION);
        }

        // Get the modification operation code based on the action
        int modificationOp;
        switch (modificationAction.toLowerCase()) {
            case LDAP_MODIFICATION_ACTION_ADD:
                modificationOp = DirContext.ADD_ATTRIBUTE;
                break;
            case LDAP_MODIFICATION_ACTION_REMOVE:
                modificationOp = DirContext.REMOVE_ATTRIBUTE;
                break;
            default:
                throw new IllegalArgumentException("Unsupported modification action: " + modificationAction + ". Only add and remove operations are supported.");
        }

        Map<String, List<String>> attributes = objectMapper.readValue((String) exchange.getMessage().getBody(), new TypeReference<Map<String, List<String>>>() {
        });

        if (attributes == null || attributes.isEmpty()) {
            throw new IllegalArgumentException("No attributes specified for update");
        }

        // Create modification items for each attribute
        ModificationItem[] mods = new ModificationItem[attributes.size()];
        int i = 0;

        for (Map.Entry<String, List<String>> entry : attributes.entrySet()) {
            String attributeName = entry.getKey();

            List<String> attributeValues = entry.getValue();
            BasicAttribute attribute = new BasicAttribute(attributeName);

            if (attributeValues != null) {
                for (String value : attributeValues) {
                    if (value != null) {
                        attribute.add(value);
                    }
                }
            }

            mods[i++] = new ModificationItem(modificationOp, attribute);

        }

        ldapTemplate.modifyAttributes(objectDn, mods);

        setBody(exchange, String.format("Successfully %s attribute %s to object %s", modificationAction, attributes, objectDn));

    }
}
