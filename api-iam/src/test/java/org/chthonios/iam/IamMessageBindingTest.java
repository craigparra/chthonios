package org.chthonios.iam;

import org.chthonios.core.sdk.ClusterPassphrases;
import org.springframework.mock.env.MockEnvironment;
import org.chthonios.iam.api.IamApi;
import org.chthonios.iam.api.IamSecureMessageApi;
import org.chthonios.iam.sdk.Iam;
import org.chthonios.iam.service.IamService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;
import java.util.function.Consumer;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Verifies peer authentication and selection of the primary and secure IAM message consumers.
 */
class IamMessageBindingTest {

    /**
     * Verifies that authenticated POSTs select the correct IAM consumer and rejected peers never reach
     * the SDK.
     *
     * @throws Exception if dispatch to an IAM endpoint fails
     */
    @Test
    void eachPathHandsTheRawMessageToItsOwnConsumer() throws Exception {
        Iam sdk = mock(Iam.class);
        var service = mock(IamService.class);
        var main = new IamApi(service);
        ReflectionTestUtils.setField(main, "sdk", sdk);
        ReflectionTestUtils.setField(main, "consumerUri", "direct:main");
        var secure = new IamSecureMessageApi(sdk);
        ReflectionTestUtils.setField(secure, "consumerUri", "direct:secure");
        var environment = new MockEnvironment().withProperty("chthonios.cluster.passphrase[0]", "current")
                .withProperty("chthonios.cluster.passphrase[1]", "previous");
        var keys = new ClusterPassphrases(environment);
        ReflectionTestUtils.setField(main, "clusterPassphrases", keys);
        ReflectionTestUtils.setField(secure, "clusterPassphrases", keys);
        var mvc = MockMvcBuilders.standaloneSetup(main, secure)
                .addPlaceholderValue("chthonios.service.iam.api.path", "/iam").build();

        String body = "{  \"value\": 1 }";
        when(sdk.requestRaw(anyString(), eq(Map.of(IAM_TOKEN, "service-token")), eq(body), any()))
                .thenAnswer(call -> {
                    Consumer<Map<String, Object>> reply = call.getArgument(3);
                    reply.accept(Map.of("x-chth-reply", "received", CLUSTER_PASSPHRASE, "must-be-filtered"));
                    return body;
                });

        for (String path : new String[]{"/iam", "/iam/exchange/iam-secure"}) {
            mvc.perform(post(path).header(IAM_TOKEN, "service-token"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(path).header(CLUSTER_PASSPHRASE, "wrong"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(path).header(CLUSTER_PASSPHRASE, "current", "previous"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(path).header(CLUSTER_PASSPHRASE, "previous").contentType("application/json").content(body)
                            .header(IAM_TOKEN, "service-token").header("Authorization", "Bearer client-token"))
                    .andExpect(status().isOk()).andExpect(content().string(body))
                    .andExpect(header().string("x-chth-reply", "received"))
                    .andExpect(header().doesNotExist(CLUSTER_PASSPHRASE));
        }
        verify(sdk).requestRaw(eq("direct:main"), anyMap(), eq(body), any());
        verify(sdk).requestRaw(eq("direct:secure"), anyMap(), eq(body), any());
        ReflectionTestUtils.setField(main, "clusterPassphrases", new ClusterPassphrases(new MockEnvironment()));
        mvc.perform(post("/iam").header(CLUSTER_PASSPHRASE, "current"))
                .andExpect(status().isUnauthorized());
        verifyNoMoreInteractions(sdk);
        verifyNoInteractions(service);
    }
}
