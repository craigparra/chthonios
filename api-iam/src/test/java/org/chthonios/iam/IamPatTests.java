package org.chthonios.iam;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iam.model.IssueTokenRequest;
import org.chthonios.iam.model.PersonalAccessToken;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
@DirtiesContext
public class IamPatTests {

    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private MockMvc mvc;

    @Test
    public void issuePATSucceeds() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("TestToken", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS"), null);
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String issueResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        PersonalAccessToken personalAccessToken = objectMapper.readValue(issueResponse, new TypeReference<>(){});

        Assertions.assertEquals("bob", personalAccessToken.subject());
        Assertions.assertEquals("TestToken", personalAccessToken.name());
        Assertions.assertEquals("DG-DEVELOPERS", personalAccessToken.roles().getFirst());

    }

    @Test
    public void verifyFails() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/auth/verify")
                        .header("x-chth-iam-token", "pat-TOKEN_THAT_DOESNT_EXIST")
                        .accept("application/json")
                )
                .andExpect(status().is4xxClientError())
                .andExpect(content().string("\"Unknown or expired token.\""));
    }

    @Test
    public void verifySucceedsWithAuthorizationHeader() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("TestToken", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS"), null);
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String issueResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        PersonalAccessToken personalAccessToken = objectMapper.readValue(issueResponse, new TypeReference<>(){});

        String verifyResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/verify")
                        .header("authorization", "Bearer " + personalAccessToken.token())
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("", verifyResponse);

        Assertions.assertEquals("bob", personalAccessToken.subject());
        Assertions.assertEquals("TestToken", personalAccessToken.name());
        Assertions.assertEquals("DG-DEVELOPERS", personalAccessToken.roles().getFirst());
    }

    @Test
    public void getPATsSucceeds() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("TestToken", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS"), LocalDateTime.now().plusWeeks(1).toInstant(ZoneOffset.UTC).toEpochMilli());
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().isOk());

        String tokensResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/tokens")
                        .header("x-chth-iam-token", tokenResponse)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<PersonalAccessToken> personalAccessTokens = objectMapper.readValue(tokensResponse, new TypeReference<>(){});

        Assertions.assertNull(personalAccessTokens.getFirst().token());
        Assertions.assertNull(personalAccessTokens.getLast().token());
    }

    @Test
    public void revokePATSucceedsAndAuthFails() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("TestToken", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS"), null);
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String patResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        PersonalAccessToken personalAccessToken = objectMapper.readValue(patResponse, new TypeReference<>(){});

        mvc.perform(MockMvcRequestBuilders.post(String.format("/auth/token/revoke/%s", personalAccessToken.id()))
                        .header("x-chth-iam-token", tokenResponse)
                )
                .andExpect(status().isOk());

        String verifyResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/verify")
                        .header("authorization", "Bearer " + personalAccessToken.token())
                        .accept("application/json")
                )
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Unknown or expired token.\"", verifyResponse);

        String tokensResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/tokens")
                        .header("x-chth-iam-token", tokenResponse)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        objectMapper.readValue(tokensResponse, new TypeReference<>(){});
    }

    @Test
    public void issuePATFilesWithBadRole() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("TestToken", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS", "ADMINS"), null);
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String issueResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Attempted to issue a token with a role that is not granted to the authorising token.\"", issueResponse);
    }

    @Test
    public void issuePATFilesWithBadAudience() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("TestToken", List.of("https://service-iam-v1.dev.chthonios.org", "https://www.google.com"), List.of("DG-DEVELOPERS"), null);
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String issueResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Attempted to issue a token with an audience url that is not granted to the authorising token.\"", issueResponse);
    }

    @Test
    public void issuePATFilesWithExpiryLongerThanAYear() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("TestToken", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS"), LocalDateTime.now().plusYears(2).toInstant(ZoneOffset.UTC).toEpochMilli());
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String issueResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Attempted to issue a token with an expiry longer than a year.\"", issueResponse);
    }

    @Test
    public void issuePATFilesWithNoAudience() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("TestToken", null, List.of("DG-DEVELOPERS"), LocalDateTime.now().plusWeeks(2).toInstant(ZoneOffset.UTC).toEpochMilli());
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String issueResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString();

        Assertions.assertEquals("\"Attempted to issue a token with no audience urls.\"", issueResponse);
    }

    @Test
    public void issuePATWithJwtAuthToken() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "jwt")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("JwtAuthorisedPAT", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS"), null);
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String issueResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        PersonalAccessToken personalAccessToken = objectMapper.readValue(issueResponse, new TypeReference<>(){});

        Assertions.assertEquals("bob", personalAccessToken.subject());
        Assertions.assertEquals("JwtAuthorisedPAT", personalAccessToken.name());
    }

    @Test
    public void authDetailsForPATToken() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("DetailsTestToken", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS"), null);
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String issueResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        PersonalAccessToken personalAccessToken = objectMapper.readValue(issueResponse, new TypeReference<>(){});

        String detailsResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/details")
                        .header("x-chth-iam-token", personalAccessToken.token())
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        AuthenticationDetails authenticationDetails = objectMapper.readValue(detailsResponse, new TypeReference<>(){});

        Assertions.assertEquals("bob", authenticationDetails.subject());
        Assertions.assertEquals("DG-DEVELOPERS", authenticationDetails.roles().getFirst());
        Assertions.assertTrue(authenticationDetails.audience().contains("https://service-iam-v1.dev.chthonios.org"));
    }

    @Test
    public void revokeAllAndVerifyListEmpty() throws Exception {
        String tokenResponse = mvc.perform(MockMvcRequestBuilders.get("/auth/token")
                        .param("username", "bob")
                        .param("password", "bobspassword")
                        .param("token-type", "uuid")
                        .accept("text/plain")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        IssueTokenRequest issueTokenRequest = new IssueTokenRequest("RevokeTestToken", List.of("https://service-iam-v1.dev.chthonios.org"), List.of("DG-DEVELOPERS"), null);
        String requestAsString = objectMapper.writeValueAsString(issueTokenRequest);

        String patResponse = mvc.perform(MockMvcRequestBuilders.post("/auth/token/issue")
                        .header("x-chth-iam-token", tokenResponse)
                        .contentType("application/json")
                        .content(requestAsString)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        PersonalAccessToken pat = objectMapper.readValue(patResponse, new TypeReference<>(){});

        mvc.perform(MockMvcRequestBuilders.post(String.format("/auth/token/revoke/%s", pat.id()))
                        .header("x-chth-iam-token", tokenResponse)
                )
                .andExpect(status().isOk());

        String listResponseAsString = mvc.perform(MockMvcRequestBuilders.get("/auth/tokens")
                        .header("x-chth-iam-token", tokenResponse)
                        .accept("application/json")
                )
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<PersonalAccessToken> remainingTokens = objectMapper.readValue(listResponseAsString, new TypeReference<>(){});

        Assertions.assertTrue(remainingTokens.isEmpty(),
                "Expected empty token list after revoking all PATs but found: " + remainingTokens.size());
    }
}
