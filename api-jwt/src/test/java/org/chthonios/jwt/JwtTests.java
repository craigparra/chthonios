package org.chthonios.jwt;

import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.jwt.sdk.Jwt;
import org.chthonios.jwt.service.TokenIssuerService;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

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
        var issued = jwt.issueSignedToken("", "", "", null, null, null, null, null, null, null, null, null);
        Assertions.assertEquals("", issued.getHeader(JWT_ISSUER));
        Assertions.assertEquals("", issued.getHeader(JWT_ALGORITHM));
        mvc.perform(MockMvcRequestBuilders.get("/signed/claims")
                        .param("token", issued.getBody())
                        .param("passphrase", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payload.iss").value("default"))
                .andExpect(jsonPath("$.header.alg").value("HS256"));
    }

    @Test
    public void simpleIssueToken () throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/signed/token?issuer="+ISSUER)
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andExpect(content().string("eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY"));
    }

    @Test
    public void issueReservedToken () throws Exception {

        String token = jwt.issueSignedToken(
                reservedIssuerName1,
                reservedIssuerSecret1,
                "RS256",
                null,
                null,
                "root",
                "[\"service-iac-v1.dev.chthonios.org\"]",null,"0","4102403760000","0","{\"scope\":\"root\"}").getBody();//${System.currentTimeMillis()+86400000} //4102403760000 year 2100

        Object parsed = jwt.getSignedClaims(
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

        String token = jwt.issueSignedToken(
                reservedIssuerName1,
                reservedIssuerSecret1,
                "RS256",
                null,
                null,
                "root",
                "[\"service-iac-v1.dev.chthonios.org\"]",null,"0","4102403760000","0","{\"complex\": {\"nested\":\"value\"}}").getBody();//${System.currentTimeMillis()+86400000} //4102403760000 year 2100

        Object parsed = jwt.getSignedClaims(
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

        String token = jwt.issueSignedToken(
                reservedIssuerName1,
                reservedIssuerSecret1,
                ALGORITHM,
                null,
                null,
                "test",
                null,null,null,"0",null,null).getBody();

        Assertions.assertThrows( Exception.class, () ->
                jwt.getSignedClaims(
                        reservedIssuerName1,
                        reservedIssuerSecret1,
                        ALGORITHM,
                        token
                ).getBody()
        );

    }

    @Test
    public void issueAndParsePrematureToken () throws Exception {

        String token = jwt.issueSignedToken(
                reservedIssuerName1,
                reservedIssuerSecret1,
                ALGORITHM,
                null,
                null,
                "test",
                null,null,null, null,"4102403760000",null).getBody();

        Assertions.assertThrows( Exception.class, () ->
                jwt.getSignedClaims(
                        reservedIssuerName1,
                        reservedIssuerSecret1,
                        ALGORITHM,
                        token
                ).getBody()
        );

    }

    @Test
    public void issueAndParseTokenAtFutureIAT () throws Exception {

        String token = jwt.issueSignedToken(
                reservedIssuerName1,
                reservedIssuerSecret1,
                ALGORITHM,
                null,
                null,
                "test",
                null,null,"4102403760000", null,null,null).getBody();

        Object parsed =  jwt.getSignedClaims(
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
        MvcResult issueResult = mvc.perform(MockMvcRequestBuilders.get("/signed/token")
                        .param("issuer", ISSUER)
                        .param("audience", "[\"example\"]")
                        .param("claims", "{\"scope\":\"read\"}")
                        .param("subject", "ignored")
                        .header(JWT_SUBJECT, "reader")
                        .accept("text/plain"))
                .andExpect(status().isOk())
                .andReturn();

        String token = issueResult.getResponse().getContentAsString();
        Assertions.assertTrue(StringUtils.isNotEmpty(token), "Issued token must be non-empty");

        // Verify the token via the HTTP endpoint and assert the iss claim is present
        MvcResult claimsResult = mvc.perform(MockMvcRequestBuilders.get("/signed/claims")
                        .param("issuer", ISSUER)
                        .param("token", token)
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
        var response = mvc.perform(MockMvcRequestBuilders.get("/signed/token")
                        .param("content", "overridden")
                        .header(JWT_CONTENT, payload)
                        .header("x-chth-test-trace", "jwt-issue")
                        .param("contentType", "text/plain")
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
        mvc.perform(MockMvcRequestBuilders.get("/issuer/keys.pem")
                        .param("issuer", reservedIssuerName1)
                        .param("passphrase", reservedIssuerSecret1)
                        .param("algorithm", "RS256")
                        .header(JWT_ISSUER_PASSPHRASE, "incorrect"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(JWT_ISSUER_PASSPHRASE));
    }

    @Test
    public void getIssuerKeys () throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/issuer/keys")
                        .param("issuer", reservedIssuerName1)
                        .param("passphrase", reservedIssuerSecret1)
                        .param("algorithm", "RS256")
                        .accept("application/json", "text/plain"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    String body = result.getResponse().getContentAsString();
                    Assertions.assertTrue(StringUtils.isNotEmpty(body), "Keys response must be non-empty");
                });
    }

    @Test
    public void issueHS256WithCustomPassphrase () throws Exception {
        String customPassphrase = "my-custom-secret-passphrase";
        String customIssuer = "custom-issuer";

        // Issue token with custom HS256 passphrase via SDK
        String token = jwt.issueSignedToken(
                customIssuer,
                customPassphrase,
                "HS256",
                null, null, null, null, null, null, null, null, null
        ).getBody();

        Assertions.assertTrue(StringUtils.isNotEmpty(token), "Token with custom passphrase must be non-empty");

        // Verify the token using the same custom passphrase
        Object parsed = jwt.getSignedClaims(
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
}
