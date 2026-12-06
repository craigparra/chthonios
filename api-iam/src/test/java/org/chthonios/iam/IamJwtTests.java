package org.chthonios.iam;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
public class IamJwtTests {

    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private MockMvc mvc;

    @Test
    public void authFails () throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","badpass")
                        .accept("text/plain")
                )
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("Bad credentials"));
    }

    @Test
    public void authSucceeds () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","bobspassword")
                        .param("token-type","jwt")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String json = new String(Base64.getDecoder().decode(tokenResponse.split("\\.")[1]));
        Map<String,Object> payload = objectMapper.readValue(json, new TypeReference<>() {});

        String detailsResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/details")
                        .header("x-chth-iam-token",tokenResponse)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        AuthenticationDetails authenticationDetails = objectMapper.readValue(detailsResponse, new TypeReference<AuthenticationDetails>() {});

        Assertions.assertEquals("bob", authenticationDetails.subject());
        Assertions.assertTrue(authenticationDetails.roles().containsAll(List.of("DG-DEVELOPERS", "DG-ADMINS")));

        Assertions.assertEquals("Chthonios", payload.get("iss"));
        Assertions.assertEquals("bob", payload.get("sub"));
        Assertions.assertTrue(!((List<String>) payload.get("aud")).isEmpty());
    }

   @Test
    public void authTTLisApplied () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","bobspassword")
                        .param("token-type","jwt")
                        .param("token-ttl","3000")
                        .param("refreshtoken-ttl","5000")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String json = new String(Base64.getDecoder().decode(tokenResponse.split("\\.")[1]));
        Map<String,Object> payload = objectMapper.readValue(json, new TypeReference<>() {});
        int iat =  (int)payload.get("iat");
        int exp =  (int)payload.get("exp");

        Assertions.assertEquals(3000 / 1000, exp - iat);
    }

    @Test
    public void refreshSucceeds () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","bobspassword")
                        .param("token-type","jwt")
                        .header("x-chth-iam-token-idle","1800000")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Thread.sleep(1000); // there seems to be an async race condition with the cache

        String refreshResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/refresh")
                        .header("x-chth-iam-token", tokenResponse)
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertNotEquals(tokenResponse, refreshResponse);
    }

    @Test
    public void verifySucceedsWithAuthorizationHeader () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","bobspassword")
                        .param("token-type","jwt")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String verifyResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/verify")
                        .header("authorization","Bearer " + tokenResponse)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("", verifyResponse);
    }

    @Test
    public void verifySucceeds () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","bobspassword")
                        .param("token-type","jwt")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String verifyResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/verify")
                        .header("x-chth-iam-token", tokenResponse)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("", verifyResponse);
    }

    @Test
    public void authorisationHeaderSucceeds () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("token-type","jwt")
                        .header("authorization","Basic Ym9iOmJvYnNwYXNzd29yZA==")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String json = new String(Base64.getDecoder().decode(tokenResponse.split("\\.")[1]));
        Map<String,Object> payload = objectMapper.readValue(json, new TypeReference<>() {});

        Assertions.assertEquals("bob", payload.get("sub"));
    }

    @Test
    public void authFailsWhenTtlExceedsMaximum() throws Exception {
        String failureResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "jwt")
                        .param("token-ttl", "604800001")
                        .accept("text/plain")
                )
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertTrue(failureResponse.contains("exp claim greater than the maximum"),
                "Expected error message to contain 'exp claim greater than the maximum' but got: " + failureResponse);
    }

    @Test
    public void verifyFailsWithBadToken() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/auth/verify")
                        .header("x-chth-iam-token", "FAKE_JWT_TOKEN")
                        .accept("text/plain")
                )
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("Unknown or expired token."));
    }

    @Test
    public void authDetailsReturnsSubjectAndRoles() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "jwt")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String detailsResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/details")
                        .header("authorization", "Bearer " + tokenResponse)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        AuthenticationDetails authenticationDetails = objectMapper.readValue(detailsResponse, new TypeReference<>() {});

        Assertions.assertEquals("bob", authenticationDetails.subject());
        Assertions.assertTrue(authenticationDetails.roles().containsAll(List.of("DG-DEVELOPERS", "DG-ADMINS")));
    }
}
