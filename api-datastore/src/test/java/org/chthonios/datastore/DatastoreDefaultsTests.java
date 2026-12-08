package org.chthonios.datastore;

import org.chthonios.datastore.sdk.Datastore;
import org.chthonios.datastore.service.Base48Sequencer;
import org.chthonios.datastore.service.DatastoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.chthonios.core.bus.Headers.DATASTORE_NAMESPACE;
import static org.chthonios.core.bus.Headers.DATASTORE_SEQUENCE_TYPE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Checks namespace and credential defaults across datastore service, HTTP and route calls.
 */
@SpringBootTest(properties = {
        "chthonios.service.datastore.default.namespace=defaults-test",
        "chthonios.service.datastore.default.iterations=7",
        "chthonios.service.datastore.default.sequence.type=base48"
})
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
class DatastoreDefaultsTests {
    @Autowired DatastoreService service;
    @Autowired Datastore sdk;
    @Autowired MockMvc mvc;

    /**
     * Checks that values stored with the configured defaults can be read through the service, HTTP and
     * bus.
     *
     * @throws Exception if a datastore read, write or sequence request fails
     */
    @Test
    void serviceHttpAndRouteShareConfiguredDefaults() throws Exception {
        service.put(null, "", null, "", "key", "value");
        assertEquals("value", service.get("defaults-test", "defaults-test", "defaults-test", "7", "key"));
        mvc.perform(get("/get/ignored/key").header(DATASTORE_NAMESPACE, "")
                        .header("x-chth-test-trace", "client-value").accept("text/plain"))
                .andExpect(status().isOk()).andExpect(content().string("value"))
                .andExpect(header().string(DATASTORE_NAMESPACE, ""))
                .andExpect(header().string("x-chth-test-trace", "client-value"))
                .andExpect(header().doesNotExist(DATASTORE_SEQUENCE_TYPE));
        assertEquals("value", sdk.get(null, null, null, null, "key").getBody());
        String first = service.increment(null, null, null, null, null, null, false);
        var next = sdk.sequence(null, null, null, null, "");
        assertEquals("", next.getHeader(DATASTORE_SEQUENCE_TYPE));
        assertNull(next.getHeader(DATASTORE_NAMESPACE));
        assertEquals(new Base48Sequencer().increment(first), next.getBody());
    }

    /**
     * Checks that later access to a newly registered namespace uses its original salt.
     *
     * @throws Exception if namespace registration or the read with the registered salt fails
     */
    @Test
    void newNamespaceRequiresItsRegisteredSalt() throws Exception {
        service.put("salt-test", "secret", "chosen-salt", null, "key", "value");
        assertEquals("value", service.get("salt-test", "secret", "chosen-salt", "7", "key"));
        assertThrows(IllegalAccessException.class, () -> service.get("salt-test", "secret", "wrong-salt", null, "key"));
    }
}
