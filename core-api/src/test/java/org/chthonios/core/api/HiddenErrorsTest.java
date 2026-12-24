package org.chthonios.core.api;

import org.chthonios.core.lang.BadRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks that a public server keeps the details of a fault in its log. */
class HiddenErrorsTest {

    private static final Exception FAULT = new RuntimeException("jdbc:h2:/secret");

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Test
    void hidesAFaultAndGivesItsId() throws Exception {
        String body = answer(true, FAULT);
        assertEquals(500, response.getStatus());
        String id = response.getHeader(CORRELATION_ID);
        assertTrue(id != null && !id.isBlank());
        assertEquals("Internal error. Quote this ID when you report it: " + id, body);
    }

    @Test
    void keepsTheIdTheRequestAlreadyHas() throws Exception {
        response.setHeader(CORRELATION_ID, "abc");
        assertEquals("Internal error. Quote this ID when you report it: abc", answer(true, FAULT));
    }

    @Test
    void tellsTheCallerAboutTheirOwnMistake() throws Exception {
        assertEquals("Empty selector.", answer(true, new BadRequestException("Empty selector.")));
    }

    @Test
    void showsEverythingUnlessTold() throws Exception {
        assertEquals("jdbc:h2:/secret", answer(false, FAULT));
    }

    private String answer(boolean hide, Exception problem) throws Exception {
        var api = new AbstractApi() {
            @Override protected String getAudience() { return "test"; }
        };
        api.objectMapper = new JsonMapper();
        ReflectionTestUtils.setField(api, "hideErrors", hide);
        var request = new MockHttpServletRequest();
        request.addHeader("Accept", "text/plain");
        return api.getExceptionResponse(request, response, problem);
    }
}
