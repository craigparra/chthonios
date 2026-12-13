package org.chthonios.jwt;

import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.jwt.model.IssueRequest;
import org.chthonios.jwt.model.KeysRequest;
import org.chthonios.jwt.model.VerifyRequest;
import org.chthonios.jwt.sdk.Jwt;
import org.chthonios.jwt.service.TokenIssuerService;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;

@SpringBootTest(webEnvironment = MOCK,classes = {})
@AutoConfigureMockMvc
@ActiveProfiles(PROFILE_IN_MEMORY)
public class JwtTests {

    @Autowired private MockMvc mvc;
    @Autowired Jwt jwt;
    @Autowired private TokenIssuerService tokenIssuerService;

    @Value(JWT_RESERVED_ISSUER_1_NAME) private String reservedIssuerName1;
    @Value(JWT_RESERVED_ISSUER_1_PASSPHRASE) private String reservedIssuerSecret1;

    private static String ISSUER = "test";
    private static String ALGORITHM = "HS256";

    /**
     * Verifies over HTTP a token issued by the SDK with blank signing parameters.
     *
     * @throws Exception if token issuance or HTTP verification fails
     */
    @Test
    public void routeAndHttpUseTheSameSigningDefaults() throws Exception {
        var issued = jwt.issue("", "", "", null, null, null, null, null, null, null, null, null);
        Assertions.assertEquals("", issued.getHeader(JWT_ISSUER));
        Assertions.assertEquals("", issued.getHeader(JWT_ALGORITHM));
        mvc.perform(post("/verify", new VerifyRequest(null, "default", null, issued.getBody())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload.iss").value("default"))
                .andExpect(jsonPath("$.header.alg").value("HS256"));
    }

    @Test
    public void simpleIssueToken () throws Exception {
        mvc.perform(post("/issue", Map.of("issuer", ISSUER))
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY"));
    }

    @Test
    public void issueReservedToken () throws Exception {

        String token = jwt.issue(
                reservedIssuerName1,
                reservedIssuerSecret1,
                "RS256",
                null,
                null,
                "root",
                "[\"service-iac-v1.dev.chthonios.org\"]",null,"0","4102403760000","0","{\"scope\":\"root\"}").getBody();//${System.currentTimeMillis()+86400000} //4102403760000 year 2100

        Object parsed = jwt.verify(
                reservedIssuerName1,
                reservedIssuerSecret1,
                "RS256",
                token
        ).getBody();

        Assertions.assertNotNull(token);
        Assertions.assertTrue(StringUtils.isNotEmpty(token));
        Assertions.assertEquals("{\"header\":{\"alg\":\"RS256\"},\"payload\":{\"iss\":\"Chthonios\",\"sub\":\"root\",\"aud\":[\"service-iac-v1.dev.chthonios.org\"],\"iat\":0,\"exp\":4102403760,\"nbf\":0,\"scope\":\"root\"},\"digest\":\"QmvNMbvn06Smg_tHPUEUfZ4TgcM55Owmx4GZkXg4mqFVxKETghPaZwD8E0X_Oh-skEEesIDZDx9Pq5DDUQxYuhqDhf19vK4ZI9-e9PgTBkzPcDRRQlx1M_oLGzBDXnnyVSS1ZJlu_Vl8V_itHMgLQMs6acJeC4IBq4P6L6BQjy9ueF0UGml7KvU1bgp4sDb_-BXHszBvzOHE1cx4Zefj0gj282fR0ohnGCcUNmR0li8n-FQ0cgXfyJk0_dwSRUTzePhHdxlQuh2UvIk9_6jATzQ9-PGDReIOAvBBYvqGbb8E03QwF90vT21f7cmhXHE5-_CZ1mjxtz11xTb9MegUCA==\"}", new ObjectMapper().writer().writeValueAsString(parsed));
        Assertions.assertEquals("eyJhbGciOiJSUzI1NiJ9.eyJpc3MiOiJDaHRob25pb3MiLCJzdWIiOiJyb290IiwiYXVkIjpbInNlcnZpY2UtaWFjLXYxLmRldi5jaHRob25pb3Mub3JnIl0sImlhdCI6MCwiZXhwIjo0MTAyNDAzNzYwLCJuYmYiOjAsInNjb3BlIjoicm9vdCJ9.QmvNMbvn06Smg_tHPUEUfZ4TgcM55Owmx4GZkXg4mqFVxKETghPaZwD8E0X_Oh-skEEesIDZDx9Pq5DDUQxYuhqDhf19vK4ZI9-e9PgTBkzPcDRRQlx1M_oLGzBDXnnyVSS1ZJlu_Vl8V_itHMgLQMs6acJeC4IBq4P6L6BQjy9ueF0UGml7KvU1bgp4sDb_-BXHszBvzOHE1cx4Zefj0gj282fR0ohnGCcUNmR0li8n-FQ0cgXfyJk0_dwSRUTzePhHdxlQuh2UvIk9_6jATzQ9-PGDReIOAvBBYvqGbb8E03QwF90vT21f7cmhXHE5-_CZ1mjxtz11xTb9MegUCA", token);

    }

    @Test
    public void issueReservedTokenWithComplexClaim () throws Exception {

        String token = jwt.issue(
                reservedIssuerName1,
                reservedIssuerSecret1,
                "RS256",
                null,
                null,
                "root",
                "[\"service-iac-v1.dev.chthonios.org\"]",null,"0","4102403760000","0","{\"complex\": {\"nested\":\"value\"}}").getBody();//${System.currentTimeMillis()+86400000} //4102403760000 year 2100

        Object parsed = jwt.verify(
                reservedIssuerName1,
                reservedIssuerSecret1,
                "RS256",
                token
        ).getBody();

        Assertions.assertNotNull(token);
        Assertions.assertTrue(StringUtils.isNotEmpty(token));
        Assertions.assertEquals("{\"header\":{\"alg\":\"RS256\"},\"payload\":{\"iss\":\"Chthonios\",\"sub\":\"root\",\"aud\":[\"service-iac-v1.dev.chthonios.org\"],\"iat\":0,\"exp\":4102403760,\"nbf\":0,\"complex\":{\"nested\":\"value\"}},\"digest\":\"kfOH9aP7Dkt4yA_AlSy8xDyxT4ZvLcEXugrQ9cSCc_VHWD4bsY3KohSJiwZ90hYYsSBRwCnthpL6JVYYma4cgwbXJPzbmxAleZ2HSh2xaneH009HLk-AfEAvqni4W7vBkkIGoeAxeKlwS3h41yHmM2B18pz-vjnJSw_iPlaNckw1fxUJLVEWqa1SEwkE1UC-Y7v_EFHgq-t5T8gVnfiRFKz9LTk4gtuADTK0wcw-XNG7sdyq3R9e4RrQ__ulR8crZb88v6fJyT1buTvsoN4PYvsu1Jak6870GRjzJUhSf4rbQsEFI0O4YMSlw-zNkLSv_V4pvhRRQ0Ryf-1a2G_01A==\"}", new ObjectMapper().writer().writeValueAsString(parsed));
        Assertions.assertEquals("eyJhbGciOiJSUzI1NiJ9.eyJpc3MiOiJDaHRob25pb3MiLCJzdWIiOiJyb290IiwiYXVkIjpbInNlcnZpY2UtaWFjLXYxLmRldi5jaHRob25pb3Mub3JnIl0sImlhdCI6MCwiZXhwIjo0MTAyNDAzNzYwLCJuYmYiOjAsImNvbXBsZXgiOnsibmVzdGVkIjoidmFsdWUifX0.kfOH9aP7Dkt4yA_AlSy8xDyxT4ZvLcEXugrQ9cSCc_VHWD4bsY3KohSJiwZ90hYYsSBRwCnthpL6JVYYma4cgwbXJPzbmxAleZ2HSh2xaneH009HLk-AfEAvqni4W7vBkkIGoeAxeKlwS3h41yHmM2B18pz-vjnJSw_iPlaNckw1fxUJLVEWqa1SEwkE1UC-Y7v_EFHgq-t5T8gVnfiRFKz9LTk4gtuADTK0wcw-XNG7sdyq3R9e4RrQ__ulR8crZb88v6fJyT1buTvsoN4PYvsu1Jak6870GRjzJUhSf4rbQsEFI0O4YMSlw-zNkLSv_V4pvhRRQ0Ryf-1a2G_01A", token);

    }

    @Test
    public void issueAndParseExpiredToken () throws Exception {

        String token = jwt.issue(
                reservedIssuerName1,
                reservedIssuerSecret1,
                ALGORITHM,
                null,
                null,
                "test",
                null,null,null,"0",null,null).getBody();

        Assertions.assertThrows( Exception.class, () ->
                jwt.verify(
                        reservedIssuerName1,
                        reservedIssuerSecret1,
                        ALGORITHM,
                        token
                ).getBody()
        );

    }

    @Test
    public void issueAndParsePrematureToken () throws Exception {

        String token = jwt.issue(
                reservedIssuerName1,
                reservedIssuerSecret1,
                ALGORITHM,
                null,
                null,
                "test",
                null,null,null, null,"4102403760000",null).getBody();

        Assertions.assertThrows( Exception.class, () ->
                jwt.verify(
                        reservedIssuerName1,
                        reservedIssuerSecret1,
                        ALGORITHM,
                        token
                ).getBody()
        );

    }

    @Test
    public void issueAndParseTokenAtFutureIAT () throws Exception {

        String token = jwt.issue(
                reservedIssuerName1,
                reservedIssuerSecret1,
                ALGORITHM,
                null,
                null,
                "test",
                null,null,"4102403760000", null,null,null).getBody();

        Object parsed =  jwt.verify(
                        reservedIssuerName1,
                        reservedIssuerSecret1,
                        ALGORITHM,
                        token
                ).getBody();

        Assertions.assertEquals("{\"header\":{\"alg\":\"HS256\"},\"payload\":{\"iss\":\"Chthonios\",\"sub\":\"test\",\"iat\":4102403760},\"digest\":\"yC9fxda6FBF130QjI_vXt8vEL9a_hdZAnVzH0WzQjMU=\"}", new ObjectMapper().writer().writeValueAsString(parsed));
    }

    @Test
    public void issueAndVerifyTokenViaMockMvc () throws Exception {
        // Issue a token via the HTTP endpoint
        MvcResult issueResult = mvc.perform(post("/issue", Map.of(
                                "issuer", ISSUER,
                                "audience", List.of("example"),
                                "claims", Map.of("scope", "read"),
                                "subject", "ignored"))
                        .header(JWT_SUBJECT, "reader")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andReturn();

        String token = issueResult.getResponse().getContentAsString();
        Assertions.assertTrue(StringUtils.isNotEmpty(token), "Issued token must be non-empty");

        // Verify the token via the HTTP endpoint and assert the iss claim is present
        MvcResult claimsResult = mvc.perform(post("/verify", new VerifyRequest(ISSUER, null, null, token))
                        .accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload.sub").value("reader"))
                .andExpect(jsonPath("$.payload.scope").value("read"))
                .andExpect(jsonPath("$.payload.aud[0]").value("example"))
                .andReturn();

        String claimsJson = claimsResult.getResponse().getContentAsString();
        Assertions.assertTrue(StringUtils.isNotEmpty(claimsJson), "Claims response must be non-empty");
        Assertions.assertTrue(claimsJson.contains("\"iss\""), "Claims must contain iss field");
        Assertions.assertTrue(claimsJson.contains(ISSUER), "Claims iss value must match issuer");
    }

    /**
     * Checks that the content header supplies the signed payload and the HTTP reply carries the
     * requested trace header.
     *
     * @throws Exception if the signed-token request cannot be processed
     */
    @Test
    public void issueRawContentViaHttp() throws Exception {
        String payload = "raw content for the signed token";
        var response = mvc.perform(post("/issue", Map.of("content", "overridden", "contentType", "text/plain"))
                        .header(JWT_CONTENT, payload)
                        .header("x-chth-test-trace", "jwt-issue")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(header().string("x-chth-test-trace", "jwt-issue"))
                .andExpect(header().doesNotExist(JWT_ALGORITHM))
                .andExpect(header().exists(JWT_HEADER))
                .andReturn().getResponse();
        String encodedPayload = response.getContentAsString().split("\\.")[1];
        Assertions.assertEquals(payload, new String(Base64.getUrlDecoder().decode(encodedPayload), StandardCharsets.UTF_8));
    }

    /**
     * Checks that an incorrect passphrase header takes precedence over the query parameter and
     * prevents key export.
     *
     * @throws Exception if the key-export request cannot be processed
     */
    @Test
    public void issuerPassphraseRequiredForKeyExport() throws Exception {
        mvc.perform(post("/keys", new KeysRequest(reservedIssuerName1, reservedIssuerSecret1, "RS256", false))
                        .header(JWT_ISSUER_PASSPHRASE, "incorrect"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(JWT_ISSUER_PASSPHRASE));
    }

    /**
     * Checks that both transports export only the public key unless the private key is asked for.
     *
     * @throws Exception if the key-export request cannot be processed
     */
    @Test
    public void exportsPublicKeysAsPemOrJson() throws Exception {
        var keys = Map.of("issuer", reservedIssuerName1, "passphrase", reservedIssuerSecret1, "algorithm", "RS256");
        String pem = mvc.perform(post("/keys", keys).accept("application/x-pem-file"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/x-pem-file"))
                .andReturn().getResponse().getContentAsString();
        Assertions.assertTrue(pem.startsWith("-----BEGIN PUBLIC KEY-----"));
        Assertions.assertFalse(pem.contains("PRIVATE"));
        Assertions.assertEquals(pem, jwt.keys(reservedIssuerName1, reservedIssuerSecret1, "RS256", false).getBody());
        mvc.perform(post("/keys", keys).accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(pem));
    }

    @Test
    public void exportsThePrivateKeyOnlyWhenAskedFor() throws Exception {
        String pem = jwt.keys(reservedIssuerName1, reservedIssuerSecret1, "RS256", true).getBody();
        Assertions.assertTrue(pem.startsWith("-----BEGIN PRIVATE KEY-----"));
        mvc.perform(post("/keys", new KeysRequest(reservedIssuerName1, reservedIssuerSecret1, "RS256", true))
                        .accept("application/x-pem-file"))
                .andExpect(status().isOk())
                .andExpect(content().string(pem));
    }

    @Test
    public void ignoresAPassphraseInTheQueryString() throws Exception {
        mvc.perform(post("/issue", Map.of("issuer", reservedIssuerName1)).queryParam("passphrase", reservedIssuerSecret1))
                .andExpect(status().isUnauthorized());
    }

    @Test
    public void issuesFromHeadersAlone() throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/issue").header(JWT_ISSUER, ISSUER).accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY"));
    }

    @Test
    public void refusesAnUnknownAlgorithmOverHttpAndBus() throws Exception {
        mvc.perform(post("/issue", Map.of("algorithm", "RSA256")))
                .andExpect(status().isBadRequest());
        var error = Assertions.assertThrows(RemoteException.class,
                () -> jwt.issue(ISSUER, null, "RSA256", null, null, null, null, null, null, null, null, null));
        Assertions.assertEquals(BadRequestException.class.getName(), error.getRemoteExceptionName());
    }

    @Test
    public void refusesAnUnsignedTokenUnlessNoneIsAskedFor() throws Exception {
        String token = jwt.issue(ISSUER, null, "none", null, null, "reader", null, null, null, null, null, null).getBody();
        mvc.perform(post("/verify", new VerifyRequest(ISSUER, null, null, token)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/verify", new VerifyRequest(ISSUER, null, "none", token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload.sub").value("reader"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/signed/token", "/signed/claims", "/issuer/keys", "/issuer/keys.pem"})
    public void oldPathsAreGone(String path) throws Exception {
        mvc.perform(MockMvcRequestBuilders.get(path)).andExpect(status().isNotFound());
    }

    /**
     * Checks that a logged request does not reveal its credentials.
     */
    @Test
    public void requestsDoNotPrintCredentials() {
        for (var request : List.of(
                new IssueRequest(ISSUER, "hidden", null, null, null, null, null, null, null, null, null, null),
                new VerifyRequest(ISSUER, "hidden", null, "hidden"),
                new KeysRequest(ISSUER, "hidden", null, false))) {
            Assertions.assertFalse(request.toString().contains("hidden"));
        }
    }

    @Test
    public void issueHS256WithCustomPassphrase () throws Exception {
        String customPassphrase = "my-custom-secret-passphrase";
        String customIssuer = "custom-issuer";

        // Issue token with custom HS256 passphrase via SDK
        String token = jwt.issue(
                customIssuer,
                customPassphrase,
                "HS256",
                null, null, null, null, null, null, null, null, null
        ).getBody();

        Assertions.assertTrue(StringUtils.isNotEmpty(token), "Token with custom passphrase must be non-empty");

        // Verify the token using the same custom passphrase
        Object parsed = jwt.verify(
                customIssuer,
                customPassphrase,
                "HS256",
                token
        ).getBody();

        String parsedJson = new ObjectMapper().writer().writeValueAsString(parsed);
        Assertions.assertTrue(parsedJson.contains("\"iss\""), "Parsed claims must contain iss field");
        Assertions.assertTrue(parsedJson.contains(customIssuer), "Parsed iss must match custom issuer");
    }

    /**
     * Checks that a private key is not exported on the default passphrase, which is the issuer's name.
     */
    @Test
    public void privateKeyExportNeedsAnExplicitPassphrase() {
        var error = Assertions.assertThrows(InvalidCredentialException.class,
                () -> tokenIssuerService.getIssuerKeys("unreserved", "", "RS256", true));
        Assertions.assertEquals("Give the issuer's passphrase to export its private key.", error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "[]", "{\"audience\":\"x\"}", "{\"issuedAt\":\"abc\"}"})
    public void refusesAMalformedBody(String body) throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/issue").contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    public void refusesAMalformedAudienceHeaderOverHttpAndBus() throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/issue").header(JWT_AUDIENCE, "\"x\""))
                .andExpect(status().isBadRequest());
        var error = Assertions.assertThrows(RemoteException.class,
                () -> jwt.issue(ISSUER, null, null, null, null, null, "\"x\"", null, null, null, null, null));
        Assertions.assertEquals("tools.jackson.databind.exc.MismatchedInputException", error.getRemoteExceptionName());
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/x-www-form-urlencoded", "text/plain"})
    public void refusesABodyThatIsNotJson(String contentType) throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/issue").contentType(contentType).content("issuer=test"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    public void signsTheSameContentOverHttpAndBus() throws Exception {
        String content = "{\"sub\":\"reader\"}";
        String token = jwt.issue(ISSUER, null, null, content, "application/json", null, null, null, null, null, null, null).getBody();
        Assertions.assertEquals(content, new String(Base64.getUrlDecoder().decode(token.split("\\.")[1])));
        mvc.perform(post("/issue", Map.of("issuer", ISSUER, "content", content, "contentType", "application/json")).accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string(token));
    }

    private MockHttpServletRequestBuilder post(String path, Object body) {
        return MockMvcRequestBuilders.post(path)
                .contentType("application/json")
                .content(new ObjectMapper().writeValueAsString(body));
    }
}
