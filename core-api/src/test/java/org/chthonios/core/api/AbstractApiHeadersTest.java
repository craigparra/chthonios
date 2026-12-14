package org.chthonios.core.api;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.Policy;
import org.chthonios.core.sdk.UseOnceToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies correlation ID selection during HTTP credential exchange and policy checks.
 */
class AbstractApiHeadersTest {
    private final AbstractApi api = new AbstractApi() {
        @Override protected String getAudience() { return "test"; }
    };
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    /**
     * Clears the thread-local request identity after each test.
     */
    @AfterEach
    void clearThreadState() {
        ThreadLocalState.clear();
        SecurityContextHolder.clearContext();
    }

    /**
     * Checks that a request without an incoming correlation ID receives a new UUID.
     *
     * @throws Exception if request header extraction fails
     */
    @Test
    void generatesAnIdWhenNoSourceSuppliesOne() throws Exception {
        String id = api.getHeaders(request).get(CORRELATION_ID);
        assertEquals(id, UUID.fromString(id).toString());
    }

    /**
     * Checks that the request correlation ID takes precedence over the ID returned by policy.
     *
     * @throws Exception if the API cannot resolve the headers for the bearer token
     */
    @Test
    void usesPolicyIdUnlessTheRequestSuppliesOne() throws Exception {
        request.addHeader("Authorization", "Bearer test-token");
        Policy policy = mock(Policy.class);
        api.setPolicy(policy);
        var reply = new RemoteExchange<String>();
        reply.setHeader(CORRELATION_ID, "policy-id");
        when(policy.authorise("test", "test-token")).thenReturn(reply);
        assertEquals("policy-id", api.getHeaders(request, false, true).get(CORRELATION_ID));

        request.addHeader("X-Chth-Correlation-Id", "client-id");
        when(policy.authorise("test", "test-token")).thenAnswer(call -> {
            assertEquals("client-id", ThreadLocalState.getCorrelationId());
            return reply;
        });
        assertEquals("client-id", api.getHeaders(request, false, true).get(CORRELATION_ID));
    }

    /**
     * Checks that credential exchange, policy and the returned headers share the correlation ID.
     *
     * @throws Exception if the API cannot exchange the credentials or resolve the policy headers
     */
    @Test
    void carriesBasicAuthExchangeIdIntoPolicyAndKeepsItOnReply() throws Exception {
        request.addHeader("Authorization", "Basic test");
        var tokens = mock(UseOnceToken.class);
        var policy = mock(Policy.class);
        api.setUseOnceToken(tokens);
        api.setPolicy(policy);
        var token = new RemoteExchange<>("test-token");
        token.setHeader(CORRELATION_ID, "basic-id");
        when(tokens.getAuthenticatedToken("Basic test")).thenReturn(token);
        when(policy.authorise("test", "test-token")).thenAnswer(call -> {
            assertEquals("basic-id", ThreadLocalState.getCorrelationId());
            var reply = new RemoteExchange<String>();
            reply.setHeader(CORRELATION_ID, "policy-id");
            return reply;
        });
        assertEquals("basic-id", api.getHeaders(request, true, true).get(CORRELATION_ID));
    }

    @Test
    void anAnonymousSpringContextStillAllowsForwardingABearerToken() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
        request.addHeader("Authorization", "Bearer forward");
        assertEquals("forward", api.getHeaders(request).get(IAM_TOKEN));
        request.addHeader(IAM_TOKEN, "preferred");
        assertEquals("preferred", api.getHeaders(request).get(IAM_TOKEN));
        assertNull(ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT));
    }

    @Test
    void onlyIamMessageTransportReceivesItsAuthorizationHeader() throws Exception {
        request.addHeader(IAM_AUTHORIZATION, "private");
        request.addHeader(IAM_AUTH_DETAILS, "fake");
        request.addHeader(IAM_AUTH_SUBJECT, "fake");
        request.addHeader("X-Chth-Iam-Auth-Roles", "fake");
        request.addHeader(IAM_PASSPHRASE, "private");
        assertEquals(Map.of(IAM_AUTHORIZATION, "private", IAM_PASSPHRASE, "private"), api.readMessageHeaders(request));
        assertNull(api.getHeaders(request).get(IAM_AUTHORIZATION));
    }

    @Test
    void noReplyPathEchoesCredentialsOrIdentity() throws Exception {
        var headers = new HashMap<String, String>();
        for (var name : List.of("Authorization", IAM_AUTHORIZATION, "X-Chth-Iam-Token", JWT_TOKEN, IAM_AUTH_DETAILS,
                IAM_AUTH_SUBJECT, "X-Chth-Iam-Auth-Roles", CLUSTER_PASSPHRASE, IAM_PASSWORD, "X-Chth-Client-Secret")) {
            headers.put(name, "private");
        }
        headers.put(CORRELATION_ID, "safe");
        var response = new MockHttpServletResponse();
        api.writeMessageHeaders(response, new HashMap<>(headers));
        var remote = new RemoteExchange<String>();
        remote.setHeaders(headers);
        api.withRequestContext(response, remote);
        api.withRequestContext(response, headers, () -> null);
        assertEquals(List.of(CORRELATION_ID), List.copyOf(response.getHeaderNames()));
        assertEquals("safe", response.getHeader(CORRELATION_ID));
    }
}
