package org.chthonios.iam.realm.oauth;

import com.nimbusds.jwt.SignedJWT;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Sends requests to the realms' OAuth endpoints and reads the replies. */
record OAuthCalls(MockMvc mvc, ObjectMapper json) {

    static final String IAM = "https://service-iam-v1.dev.chthonios.org";
    static final String IAC = "https://service-iac-v1.dev.chthonios.org";
    static final String REFUSED = "Unknown client, wrong secret, or this account may not swap a password for a token.";

    record Reply(int status, Map<String, Object> body, MvcResult result) {

        String token() {
            assertEquals(200, status, () -> body.toString());
            return (String) body.get("access_token");
        }

        String header(String name) {
            return result.getResponse().getHeader(name);
        }

        /** Checks that this is the error, with a description and nothing else. */
        Reply refused(int expectedStatus, String error) {
            assertEquals(expectedStatus, status, () -> body.toString());
            assertEquals(error, body.get("error"));
            assertEquals(Set.of("error", "error_description"), body.keySet());
            return this;
        }
    }

    Reply send(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mvc.perform(request).andReturn();
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> body = content.isEmpty() ? Map.of() : json.readValue(content, new TypeReference<>() {
        });
        return new Reply(result.getResponse().getStatus(), body, result);
    }

    Reply fetch(String path) throws Exception {
        return send(get(path));
    }

    /** Posts a form, with names and values in turn. */
    Reply form(String path, String authorization, String... fields) throws Exception {
        return send(request(path, authorization, fields));
    }

    Reply token(String realm, String id, String secret, String... fields) throws Exception {
        return send(tokenRequest(realm, id, secret, fields));
    }

    MockHttpServletRequestBuilder tokenRequest(String realm, String id, String secret, String... fields) {
        return request("/realms/" + realm + "/oauth2/token", basic(id, secret), fields)
                .param("grant_type", "client_credentials");
    }

    static MockHttpServletRequestBuilder request(String path, String authorization, String... fields) {
        MockHttpServletRequestBuilder request = post(path);
        if (authorization != null) {
            request.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        for (int i = 0; i < fields.length; i += 2) {
            request.param(fields[i], fields[i + 1]);
        }
        return request;
    }

    static String basic(String id, String secret) {
        return "Basic " + Base64.getEncoder().encodeToString((id + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    static Map<String, Object> claims(String token) throws Exception {
        return SignedJWT.parse(token).getPayload().toJSONObject();
    }

    static List<String> audience(String token) throws Exception {
        return SignedJWT.parse(token).getJWTClaimsSet().getAudience();
    }
}
