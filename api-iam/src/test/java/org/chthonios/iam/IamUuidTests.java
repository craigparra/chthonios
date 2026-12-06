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
import java.util.UUID;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
public class IamUuidTests {

    @Autowired private MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    public void authFails () throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","badpass")
                        .accept("application/json")
                )
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"Bad credentials\""));
    }

    @Test
    public void authSucceeds () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","bobspassword")
                        .param("token-type","uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        UUID.fromString(new String(Base64.getDecoder().decode(tokenResponse)));
        Assertions.assertEquals("YWI0ZDAzMWYtODYwOS00ZjAyLWE2MzYtZTlhZDJiZGQzMmFm".length(), tokenResponse.length());

        String detailsResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/details")
                        .header("x-chth-iam-token", tokenResponse)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        AuthenticationDetails authenticationDetails = objectMapper.readValue(detailsResponse, new TypeReference<>() {});

        Assertions.assertEquals("bob", authenticationDetails.subject());
        Assertions.assertTrue(authenticationDetails.roles().containsAll(List.of("DG-DEVELOPERS", "DG-ADMINS")));
    }

    @Test
    public void refreshSucceeds () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username","bob")
                        .param("password","bobspassword")
                        .param("token-type","uuid")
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
                        .param("token-type","uuid")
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
                        .param("token-type","uuid")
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
    public void verifyFails () throws Exception {
         mvc.perform(MockMvcRequestBuilders.get("/auth/verify")
                        .header("x-chth-iam-token","TOKEN_THAT_DOESNT_EXIST")
                        .accept("application/json")
                )
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"Unknown or expired token.\""));
    }

    @Test
    public void authorisationHeaderSucceeds () throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("token-type","uuid")
                        .header("authorization","Basic Ym9iOmJvYnNwYXNzd29yZA==")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        UUID.fromString(new String(Base64.getDecoder().decode(tokenResponse)));
        Assertions.assertEquals("YWI0ZDAzMWYtODYwOS00ZjAyLWE2MzYtZTlhZDJiZGQzMmFm".length(), tokenResponse.length());
    }

    @Test
    public void authFailsWhenTtlExceedsMaximum() throws Exception {
        String failureResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .param("token-ttl", "604801000")
                        .accept("text/plain")
                )
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertTrue(failureResponse.contains("TTL greater than the maximum"),
                "Expected error message to contain 'TTL greater than the maximum' but got: " + failureResponse);
    }

    @Test
    public void authFailsWhenIdleExceedsMaximum() throws Exception {
        String failureResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .param("token-ttl", "0")
                        .param("token-idle", "259201000")
                        .accept("text/plain")
                )
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertTrue(failureResponse.contains("idle time greater than the maximum"),
                "Expected error message to contain 'idle time greater than the maximum' but got: " + failureResponse);
    }
}
