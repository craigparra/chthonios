package org.chthonios.cache;

import org.chthonios.cache.sdk.Cache;
import org.chthonios.cache.service.CacheService;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.chthonios.core.bus.Headers.CACHE_OPERATION;
import static org.chthonios.core.bus.Headers.CACHE_OPERATION_STASH;
import static org.chthonios.core.bus.Headers.EXCEPTION;
import static org.chthonios.core.conf.Properties.CACHE_QUEUE_URI_SDK;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK, properties = "chthonios.service.cache.default.idle.seconds=1")
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
public class CacheStashTests {

    @Autowired private CacheService service;
    @Autowired private Cache sdk;
    @Autowired private MockMvc mvc;
    @Value(CACHE_QUEUE_URI_SDK) private String uri;

    @Test
    void aKeyWorksOnce() throws Exception {
        String value = "p\"a\\s  s\nwörd";
        String key = service.stash(value, null);
        assertTrue(key.matches("[A-Za-z0-9_-]{43}"));
        assertNotEquals(key, service.stash(value, null));
        assertEquals(value, service.unstash(key));
        var used = assertThrows(ResourceNotFoundException.class, () -> service.unstash(key));
        var unknown = assertThrows(ResourceNotFoundException.class, () -> service.unstash("unknown"));
        assertEquals(unknown.getMessage(), used.getMessage());
    }

    @Test
    void expiresByTtlAndNotByIdle() throws Exception {
        String brief = service.stash("brief", "1");
        String kept = service.stash("kept", "60");
        Thread.sleep(2500);
        assertThrows(ResourceNotFoundException.class, () -> service.unstash(brief));
        assertEquals("kept", service.unstash(kept));
    }

    @Test
    void oneWinnerUnderConcurrency() throws Exception {
        int callers = 16;
        String key = service.stash("secret", "60");
        var start = new CountDownLatch(1);
        List<Future<String>> replies = new ArrayList<>();
        int winners = 0;
        try (var pool = Executors.newFixedThreadPool(callers)) {
            for (int i = 0; i < callers; i++) {
                replies.add(pool.submit(() -> {
                    start.await();
                    return service.unstash(key);
                }));
            }
            start.countDown();
            for (var reply : replies) {
                try {
                    assertEquals("secret", reply.get());
                    winners++;
                } catch (ExecutionException e) {
                    assertInstanceOf(ResourceNotFoundException.class, e.getCause());
                }
            }
        }
        assertEquals(1, winners);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "soon"})
    void refusesATtlThatIsNotPositive(String ttl) {
        assertThrows(BadRequestException.class, () -> service.stash("value", ttl));
    }

    @Test
    void refusesEmptyInput() {
        assertThrows(BadRequestException.class, () -> service.stash("", null));
        assertThrows(BadRequestException.class, () -> service.stash(null, null));
        assertThrows(BadRequestException.class, () -> service.unstash(""));
        assertThrows(BadRequestException.class, () -> service.unstash(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"one  two", "{\"a\": 1}", "null", "p\"a\\s\nwörd"})
    void theSdkReturnsTheExactText(String value) throws Exception {
        String key = sdk.stash(value, "60").getBody();
        assertEquals(value, sdk.unstash(key).getBody());
        var used = assertThrows(RemoteException.class, () -> sdk.unstash(key));
        assertEquals(ResourceNotFoundException.class.getName(), used.getRemoteExceptionName());
    }

    @Test
    void theSdkRefusesAMissingValue() {
        var refused = assertThrows(RemoteException.class, () -> sdk.stash(null));
        assertEquals(BadRequestException.class.getName(), refused.getRemoteExceptionName());
    }

    @Test
    void theSdkAppliesTheDefaultTtl() throws Exception {
        assertEquals("value", sdk.unstash(sdk.stash("value").getBody()).getBody());
    }

    private static MockHttpServletRequestBuilder send(String path, String text, String accept) {
        return post(path).contentType("text/plain;charset=UTF-8")
                .content(text.getBytes(StandardCharsets.UTF_8)).accept(accept);
    }

    private String reply(MockHttpServletRequestBuilder request) throws Exception {
        byte[] body = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return new String(body, StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @ValueSource(strings = {"one  two", "{\"a\": 1}", "null", "p\"a\\s\nwörd"})
    void httpReturnsTheExactText(String value) throws Exception {
        String key = reply(send("/stash?ttl=60", value, "text/plain"));
        assertTrue(key.matches("[A-Za-z0-9_-]{43}"));
        assertEquals(value, reply(send("/unstash", key, "text/plain")));
        mvc.perform(send("/unstash", key, "text/plain")).andExpect(status().isNotFound());
    }

    @Test
    void httpCanReplyWithAJsonString() throws Exception {
        String key = reply(send("/stash", "{\"a\": 1}", "text/plain"));
        assertEquals("\"{\\\"a\\\": 1}\"", reply(send("/unstash", key, "application/json")));
    }

    @Test
    void httpRefusesBadInput() throws Exception {
        mvc.perform(send("/stash?ttl=0", "value", "text/plain")).andExpect(status().isBadRequest());
        mvc.perform(send("/stash", "", "text/plain")).andExpect(status().isBadRequest());
        mvc.perform(send("/unstash", "", "text/plain")).andExpect(status().isBadRequest());
    }

    @Test
    void httpHasNoGet() throws Exception {
        assertNotEquals(200, mvc.perform(get("/unstash")).andReturn().getResponse().getStatus());
    }

    @Test
    void aMalformedBusValueIsNotRepeatedInTheError() throws Exception {
        var headers = new HashMap<String, Object>();
        String body = sdk.requestRaw(uri, Map.of(CACHE_OPERATION, CACHE_OPERATION_STASH), "hunter2", headers::putAll);
        assertEquals(BadRequestException.class.getName(), headers.get(EXCEPTION));
        assertFalse((headers + body).contains("hunter2"));
    }

    @Test
    void textRepliesDeclareUtf8() throws Exception {
        mvc.perform(send("/unstash", service.stash("wörd", null), "text/plain"))
                .andExpect(header().string("Content-Type", "text/plain;charset=UTF-8"));
    }

    @Test
    void aPastedKeyMayHaveSurroundingWhitespace() throws Exception {
        assertEquals("value", service.unstash(" " + service.stash("value", null) + "\r\n"));
        assertThrows(BadRequestException.class, () -> service.unstash(" \n"));
    }

    @Test
    void aKeyNeverLooksLikeACommandLineOption() throws Exception {
        for (int i = 0; i < 500; i++) assertFalse(service.stash("x", null).startsWith("-"));
    }

    @Test
    void aMissingKeyIsEmptyToEveryClientOperation() throws Exception {
        assertEquals("", sdk.<Object>get("missing-ns", "pass", null, null, "missing").getBody());
        assertEquals("", sdk.<Object>remove("missing-ns", "pass", null, null, "missing").getBody());
        assertEquals("", sdk.<Object>evict("missing-ns", "pass", null, null, "missing").getBody());
    }
}
