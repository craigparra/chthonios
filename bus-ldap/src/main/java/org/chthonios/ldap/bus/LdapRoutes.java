package org.chthonios.ldap.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.apache.camel.Exchange;

import org.chthonios.ldap.sdk.Ldap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.naming.NamingEnumeration;
import javax.naming.directory.Attribute;
import javax.naming.directory.BasicAttributes;
import javax.naming.directory.SearchResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;

/**
 * <p>Route definitions for accessing LDAP directory service components.</p>
 * <p>
 *   PRIVILEGED.QUEUE.ADAPTER.INBOUND.LDAP
 * </p>
 *
 * @since 1.0.0
 */
@Component (LDAP_ROUTES)
public class LdapRoutes extends AbstractProcessor {

    @Value(LDAP_QUEUE_ID)
    private String id;
    @Value(LDAP_QUEUE_URI)
    private String uri;

    @Value(LDAP_DEFAULT_BASE)
    private String ldapBase;
    @Value(LDAP_DEFAULT_SCOPE)
    private String ldapScope;
    @Value(LDAP_DEFAULT_PAGE_SIZE)
    private String defaultPageSize;

    /**
     * Configures the LDAP adapter route that handles search queries and attribute update
     * operations dispatched from the {@link Ldap} SDK client.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {

        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.uri)
                .id(this.id)
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .choice()
                    .when(header(LDAP_OPERATION).isEqualToIgnoreCase(LDAP_OPERATION_UPDATE_ATTRIBUTE))
                        .log("Processing LDAP attribute update for "+CORRELATION_ID+" ${header."+CORRELATION_ID+"}")
                        .to("direct:ldap-updateLdapAttribute")
                        .log("LDAP update completed for "+CORRELATION_ID+" ${header."+CORRELATION_ID+"}")
                .otherwise()
                    .setHeader(LDAP_BASE).groovy("headers['"+LDAP_BASE+"']?:'" + this.ldapBase + "'")
                    .setHeader(LDAP_SCOPE).groovy("headers['"+LDAP_SCOPE+"']?:'" + this.ldapScope + "'")
                    .setHeader(LDAP_PAGE_SIZE).groovy("headers['"+LDAP_PAGE_SIZE+"']?:'" + this.defaultPageSize + "'")
                    .process(exchange -> {
                        String body = exchange.getMessage().getBody(String.class);
                        if (body == null || body.trim().isEmpty()) {
                            throw new IllegalArgumentException("LDAP query body is null or empty");
                        }
                        Object messageBody = getObjectMapper().readValue(body, Object.class);
                        exchange.getMessage().setBody(messageBody);
                    })
                    .log("Querying LDAP for "+CORRELATION_ID+" ${header."+CORRELATION_ID+"}.")
                    .toD("ldap:"+LDAP_CONTEXT+"?base=${header."+LDAP_BASE+"}&scope=${header."+LDAP_SCOPE+"}&pageSize=${header."+LDAP_PAGE_SIZE+"}")
                    .filter(simple("${header."+EXCEPTION+"} == null"))
                    .process(this)
                    .log("LDAP query completed for "+CORRELATION_ID+" ${header."+CORRELATION_ID+"}.")
                .end();

        from("direct:ldap-updateLdapAttribute")
                .id("LDAP - Update Attribute")
                .process(CORRELATION_PROCESSOR)
                .bean(LDAP_UPDATE_PROCESSOR);
    }

    /**
     * Processes a raw LDAP search result list into a structured list of attribute maps.
     * Each {@link javax.naming.directory.SearchResult} entry is converted to a
     * {@code Map<String, List<String>>} keyed by LDAP attribute ID.
     *
     * @param exchange the Camel exchange carrying the LDAP search results in its body
     * @throws Exception if the exchange body cannot be cast or processed
     */
    @Override
    public void process(Exchange exchange) throws Exception {

        List<SearchResult> searchResult = (List<SearchResult>) exchange.getMessage().getBody();
        List<Map<String,List<String>>> resultList = new ArrayList<>();

        for (SearchResult sr : searchResult) {
            Map<String,List<String>> result = new HashMap<String,List<String>>();

            BasicAttributes attributes = (BasicAttributes) sr.getAttributes();
            NamingEnumeration<? extends Attribute> attrEnum = attributes.getAll();

            while (attrEnum.hasMore()) {
                Attribute attr = attrEnum.next();
                // Check if the attribute has any values
                if (attr.size() > 0) {
                    NamingEnumeration<?> valuesEnum = attr.getAll();
                    List<String> values = new ArrayList<>();
                    while (valuesEnum.hasMore()) {
                        values.add(valuesEnum.next().toString());
                    }
                    result.put(attr.getID(), values);
                }

            }

            resultList.add(result);
        }
        setBody(exchange, resultList);
    }

}
