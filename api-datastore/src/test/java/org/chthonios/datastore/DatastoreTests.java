package org.chthonios.datastore;

import org.chthonios.datastore.sdk.Datastore;
import org.chthonios.datastore.service.Base48Sequencer;
import org.chthonios.datastore.service.Base64Sequencer;
import org.chthonios.datastore.service.NumericSequencer;
import org.chthonios.datastore.service.RandomMnemonicGenerator;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.mock.MockEndpoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.DATASTORE_KEY;
import static org.chthonios.core.bus.Headers.ENCRYPTION_PASSPHRASE;
import static org.chthonios.core.bus.Headers.POLICY_AUDIENCE;
import static org.chthonios.core.conf.Components.PACKAGE_CORE_CONF_JACKSON;
import static org.chthonios.core.conf.Components.PACKAGE_ENCRYPTION_SERVICE;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK,classes = {})
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
@ComponentScan(basePackages = {
        PACKAGE_ENCRYPTION_SERVICE,
        PACKAGE_CORE_CONF_JACKSON
})
public class DatastoreTests {

    Logger logger = LoggerFactory.getLogger(DatastoreTests.class);

    @Autowired private MockMvc mvc;
    @Autowired Datastore datastore;
    @Autowired RandomMnemonicGenerator randomMnemonicGenerator;
    @Autowired CamelContext camelContext;
    @Autowired ProducerTemplate producerTemplate;

    @AfterEach
    public void cleanup() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/clear/ns")).andExpect(status().isOk());
    }

    /**
     * Round-trips a JSON document through the datastore API and checks header precedence and
     * credential filtering.
     *
     * @throws Exception if the datastore write or read request fails
     */
    @Test
    public void storedJsonKeepsItsHttpRepresentation() throws Exception {
        String payload = "{\"items\":[1,2]}";
        mvc.perform(MockMvcRequestBuilders.post("/put/ns/ignored")
                        .header(DATASTORE_KEY, "document")
                        .queryParam("passphrase", "ignored")
                        .header(ENCRYPTION_PASSPHRASE, "ns")
                        .header(CORRELATION_ID, "datastore-test")
                        .contentType("application/json").content(payload))
                .andExpect(status().isOk())
                .andExpect(content().json(payload))
                .andExpect(header().string(DATASTORE_KEY, "document"))
                .andExpect(header().string(CORRELATION_ID, "datastore-test"))
                .andExpect(header().doesNotExist(ENCRYPTION_PASSPHRASE));

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/document").queryParam("passphrase", "wrong"))
                .andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/document"))
                .andExpect(status().isOk()).andExpect(content().json(payload));
        mvc.perform(MockMvcRequestBuilders.get("/map/ns"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.document").value(payload));
        mvc.perform(MockMvcRequestBuilders.get("/remove/ns/document").accept("text/plain"))
                .andExpect(status().isOk()).andExpect(content().string(payload));
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/document").accept("text/plain"))
                .andExpect(status().isOk()).andExpect(content().string(""));
    }

    @Test
    public void simplePut ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));
    }

    @Test
    public void simplePutTwice ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));
    }

    @Test
    public void simpleGet ()  throws Exception {
        datastore.put("ns","ns","ns","1","key","value");
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));
    }

    @Test
    public void simpleGetMultiWord ()  throws Exception {
        datastore.put("ns","ns","ns","1","key","one two three");
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("one two three"));
    }

    @Test
    public void simpleGetNull ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
    }

    @Test
    public void simpleMap ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key2")
                        .content("one two three")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("one two three"));

        mvc.perform(MockMvcRequestBuilders.get("/map/ns")
                .contentType("text/plain")
                .accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"key2\":\"one two three\",\"key\":\"value\"}"));
    }

    @Test
    public void simpleNumericSeq ()  throws Exception {
        NumericSequencer sequencer = new NumericSequencer();
        String seq = "";
        for (int i = 0; i <= 20; i++) {
            seq = sequencer.increment(seq);
        }
        Assertions.assertEquals("20",seq);
    }

    @Test
    public void simpleBase64Seq ()  throws Exception {
        Base64Sequencer sequencer = new Base64Sequencer();
        String seq = "";
        for (int i = 0; i <= 200; i++) {
            seq = sequencer.increment(seq);
        }
        Assertions.assertEquals("di",seq);
    }

    @Test
    public void simpleBase48Seq ()  throws Exception {
        Base48Sequencer sequencer = new Base48Sequencer();
        String seq = "";
        for (int i = 0; i <= 200; i++) {
            seq = sequencer.increment(seq);
        }
        Assertions.assertEquals("j0",seq);
    }
    @Test
    public void simpleSeq ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/sequence/ns/numeric")
                .contentType("text/plain")
                .accept("text/plain"))
                    .andExpect(status().isOk())
                .andExpect(content().string("0"));
        mvc.perform(MockMvcRequestBuilders.get("/sequence/ns/numeric")
                .contentType("text/plain")
                .accept("text/plain"))
                    .andExpect(status().isOk())
                .andExpect(content().string("1"));
        mvc.perform(MockMvcRequestBuilders.get("/sequence/ns/base64")
                .contentType("text/plain")
                .accept("text/plain"))
                    .andExpect(status().isOk())
                .andExpect(content().string("a"));
    }

    @Test
    public void simpleMnemonicSeq ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/sequence/ns/numeric?mnemonic=true")
                        .contentType("text/plain")
                        .accept("text/plain"))
                    .andExpect(status().isOk())
                .andExpect(content().string("chocolatey-bossanova-0"));
        mvc.perform(MockMvcRequestBuilders.get("/sequence/ns/numeric?mnemonic=true")
                        .contentType("text/plain")
                        .accept("text/plain"))
                    .andExpect(status().isOk())
                .andExpect(content().string("amazing-security-1"));
        mvc.perform(MockMvcRequestBuilders.get("/sequence/ns/base64?mnemonic=true")
                        .contentType("text/plain")
                        .accept("text/plain"))
                    .andExpect(status().isOk())
                .andExpect(content().string("timeless-impressionism-a"));
    }

    @Test
    public void simpleMnemonicWeb ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/random/mnemonic?salt=0")
                        .contentType("text/plain")
                        .accept("text/plain"))
                    .andExpect(status().isOk())
                .andExpect(content().string("chocolatey-bossanova"));

    }

    @Test
    public void simpleMnemonic ()  throws Exception {
        var mnemonic = randomMnemonicGenerator.generate();
        for (int i = 0; i <= 2; i++) {
            logger.info(randomMnemonicGenerator.generate());
        }
        Assertions.assertNotEquals("j0",mnemonic);
    }

    @Test
    public void simpleMnemonicSalt ()  throws Exception {
        Base48Sequencer sequencer = new Base48Sequencer();
        String seq = "";
        var mnemonic = "";
        for (int i = 0; i <= 200; i++) {
            seq = sequencer.increment(seq);
            mnemonic = randomMnemonicGenerator.generate(seq);
        }
        Assertions.assertEquals("spotless-generativity",mnemonic);
    }

    @Test
    public void removeViaHttp () throws Exception {
        datastore.put("ns","ns","ns","1","key","value");
        mvc.perform(MockMvcRequestBuilders.get("/remove/ns/key")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
    }

    @Test
    public void clearViaHttp () throws Exception {
        datastore.put("ns","ns","ns","1","key1","value1");
        datastore.put("ns","ns","ns","1","key2","value2");
        mvc.perform(MockMvcRequestBuilders.get("/clear/ns"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/map/ns")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("{}"));
    }

    @Test
    public void rePutAfterRemove () throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key")
                        .content("v1")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("v1"));

        mvc.perform(MockMvcRequestBuilders.get("/remove/ns/key")
                        .accept("text/plain"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key")
                        .content("v2")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("v2"));

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("v2"));
    }

    @Test
    public void base48SequenceViaHttp () throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/sequence/ns/base48")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.emptyString())));
    }

    @Test
    public void dataStoreIdempotentRepositorySucceeds () throws Exception {
        MockEndpoint mock = camelContext.getEndpoint("mock:datastore-test-ir", MockEndpoint.class);
        mock.expectedMessageCount(1);

        producerTemplate.request("direct:datastore-test-ir", exchange -> {});
        producerTemplate.request("direct:datastore-test-ir", exchange -> {});

        mock.assertIsSatisfied();
    }

}
