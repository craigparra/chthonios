package org.chthonios.cache;


import org.chthonios.core.model.RemoteExchange;
import org.chthonios.cache.sdk.Cache;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.mock.MockEndpoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.chthonios.core.bus.Headers.CACHE_IDLE;
import static org.chthonios.core.bus.Headers.CACHE_NAMESPACE;
import static org.chthonios.core.bus.Headers.CACHE_TTL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK,classes = {})
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
public class CacheTests {

    @Autowired private MockMvc mvc;
    @Autowired Cache Cache;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    CamelContext camelContext;
    @Autowired
    ProducerTemplate producerTemplate;

    @AfterEach
    public void cleanup() throws Exception {
        Cache.clear("ns","ns","ns","1");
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
    public void simpleGet ()  throws Exception {
        var reply = Cache.put("ns", "", null, null, "key", "value", "");
        assertEquals("", reply.getHeader(CACHE_TTL));
        assertEquals("0", reply.getHeader(CACHE_IDLE));
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .header("x-chth-test-trace", "cache-read")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(header().string("x-chth-test-trace", "cache-read"))
                .andExpect(header().doesNotExist(CACHE_NAMESPACE))
                .andExpect(header().doesNotExist(CACHE_TTL))
                .andExpect(content().string("value"));
    }

    @Test
    public void richPut ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/put/ns/key")
                        .content("{\"name\":\"john\"}")
                        .contentType("application/json")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"name\":\"john\"}"));
    }

    @Test
    public void richGet ()  throws Exception {

        RemoteExchange<Map> res = Cache.put("ns","ns","ns","1","key", Map.of("name","john"),"60");

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"name\":\"john\"}"));
    }

    @Test
    public void simplePutPlusLocal ()  throws Exception {
        RemoteExchange<Map> res = Cache.put("ns","ns","ns","1","key", Map.of("name","john"),"60", true);

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"name\":\"john\"}"));
    }

    @Test
    public void simplePutInvalidatesLocal ()  throws Exception {
        RemoteExchange<Map> res = Cache.put("ns","ns","ns","1","key", Map.of("name","john"),"60", true);
        res = Cache.put("ns","ns","ns","1","key", Map.of("name","ben"),"60", true);

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .content("value")
                        .contentType("text/plain")
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"name\":\"ben\"}"));
    }

    @Test
    public void simpleGetMultiWord ()  throws Exception {
        Cache.put("ns","ns","ns","1","key","one two three","60");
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
    public void simpleAddToList ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/add/ns/index/0")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));
    }

    @Test
    public void simpleGetFromList ()  throws Exception {
        Cache.add("ns","ns","ns","1","value",0);
        mvc.perform(MockMvcRequestBuilders.get("/get/ns/index/0")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));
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

        var result = mvc.perform(MockMvcRequestBuilders.get("/map/ns"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Map<String, Object> map = objectMapper.readValue(result, new TypeReference<Map<String, Object>>(){});
        assert map.get("key2").equals("one two three");
        assert map.get("key").equals("value");
    }

    @Test
    public void simpleList ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/push/ns")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.post("/push/ns")
                        .content("value2")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value2"));

        mvc.perform(MockMvcRequestBuilders.get("/list/ns"))
                .andExpect(status().isOk())
                .andExpect(content().string("[\"value\",\"value2\"]"))  ;
    }

    @Test
    public void simpleEnqueue ()  throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/enqueue/ns")
                        .content("value")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.get("/size/ns"))
                .andExpect(status().isOk())
                .andExpect(content().string("1"));
    }

    @Test
    public void simpleFirstAndLast ()  throws Exception {
        Cache.add("ns","ns","ns","1","value",0);
        mvc.perform(MockMvcRequestBuilders.get("/first/ns")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.get("/last/ns")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));
    }

    @Test
    public void simplePop ()  throws Exception {
        Cache.add("ns","ns","ns","1","value",0);
        mvc.perform(MockMvcRequestBuilders.get("/pop/ns")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.get("/size/ns"))
                .andExpect(status().isOk())
                .andExpect(content().string("0"));
    }

    @Test
    public void simpleDequeue ()  throws Exception {
        Cache.add("ns","ns","ns","1","value",0);
        mvc.perform(MockMvcRequestBuilders.get("/dequeue/ns")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.get("/size/ns"))
                .andExpect(status().isOk())
                .andExpect(content().string("0"));
    }

    @Test
    public void simpleRemoveFromList ()  throws Exception {
        Cache.add("ns","ns","ns","1","value",0);
        mvc.perform(MockMvcRequestBuilders.get("/remove/ns/index/0")
                        .contentType("text/plain")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("value"));

        mvc.perform(MockMvcRequestBuilders.get("/size/ns"))
                .andExpect(status().isOk())
                .andExpect(content().string("0"));
    }

    @Test
    public void evictFromMap () throws Exception {
        Cache.put("ns","ns","ns","1","key","value","60");
        mvc.perform(MockMvcRequestBuilders.get("/evict/ns/key")
                        .accept("text/plain"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
    }

    @Test
    public void removeByKey () throws Exception {
        Cache.put("ns","ns","ns","1","key","one  two","60");
        mvc.perform(MockMvcRequestBuilders.get("/remove/ns/key")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("one  two"));

        mvc.perform(MockMvcRequestBuilders.get("/get/ns/key")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
    }

    @Test
    public void clearNamespace () throws Exception {
        Cache.put("ns","ns","ns","1","key1","value1","60");
        Cache.put("ns","ns","ns","1","key2","value2","60");
        mvc.perform(MockMvcRequestBuilders.get("/clear/ns"))
                .andExpect(status().isOk());

        mvc.perform(MockMvcRequestBuilders.get("/map/ns"))
                .andExpect(status().isOk())
                .andExpect(content().string("{}"));
    }

    @Test
    public void cacheIdempotentRepositorySucceeds () throws Exception {
        MockEndpoint mock = camelContext.getEndpoint("mock:cache-test-ir", MockEndpoint.class);
        mock.expectedMessageCount(1);

        producerTemplate.request("direct:cache-test-ir", exchange -> {});
        producerTemplate.request("direct:cache-test-ir", exchange -> {});

        mock.assertIsSatisfied();
    }
}
