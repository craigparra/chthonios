package org.chthonios.iam;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.sdk.Policy;
import org.chthonios.iam.api.IamApi;
import org.chthonios.iam.model.IssueTokenRequest;
import org.chthonios.iam.service.IamService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.chthonios.core.bus.Headers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Checks operation-specific authorisation and request-state cleanup on the IAM REST API.
 */
class IamApiPolicyTest {
    /**
     * Checks that policy rejection prevents IAM service calls and clears the request identity.
     *
     * @throws Exception if the policy mock cannot be configured or verified
     */
    @Test
    void deniedOperationsStopBeforeTheIamServiceAndClearRequestState() throws Exception {
        IamService iam = mock(IamService.class);
        Policy policy = mock(Policy.class);
        IamApi api = new IamApi(iam);
        api.setPolicy(policy);
        ReflectionTestUtils.setField(api, "audience", "iam-test");
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer test-token");
        request.addHeader(CORRELATION_ID, "iam-request");
        var response = new MockHttpServletResponse();

        when(policy.authorise(eq("iam-test"), eq("test-token"), anyString())).thenAnswer(call -> {
            assertEquals("iam-request", ThreadLocalState.getCorrelationId());
            throw new UnauthorisedAccessException("Operation denied");
        });

        var pat = new IssueTokenRequest("test", List.of("iam-test"), List.of(), null);
        assertThrows(UnauthorisedAccessException.class, () -> api.postIssuePersonalAccessToken(request, response, pat));
        assertThrows(UnauthorisedAccessException.class, () -> api.getGetPersonalAccessTokens(request, response));
        assertThrows(UnauthorisedAccessException.class, () -> api.postRevokePersonalAccessToken(request, response, "id"));
        assertThrows(UnauthorisedAccessException.class, () -> api.getVerifyToken(request, response, null, null));
        assertThrows(UnauthorisedAccessException.class, () -> api.getAuthDetails(request, response, null));

        verify(policy).authorise("iam-test", "test-token", IAM_OPERATION_ISSUE);
        verify(policy).authorise("iam-test", "test-token", IAM_OPERATION_TOKENS);
        verify(policy).authorise("iam-test", "test-token", IAM_OPERATION_REVOKE);
        verify(policy, times(2)).authorise("iam-test", "test-token", IAM_OPERATION_VERIFY);
        verifyNoInteractions(iam);
        assertTrue(ThreadLocalState.headers.get().isEmpty());
        assertNull(response.getHeader(IAM_TOKEN));
        assertNull(response.getHeader(IAM_AUTH_DETAILS));
    }
}
