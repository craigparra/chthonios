package org.chthonios.iac.api;

import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.document.DocumentStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Checks that a public server doesn't let a writer's document run scripts on its own address. */
class DocumentSandboxTest {

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "image/svg+xml", "text/plain"})
    void sandboxesEveryDocumentWhenTold(String type) throws Exception {
        var headers = served(true, type);
        assertEquals("sandbox", headers.getFirst("Content-Security-Policy"));
        assertEquals("nosniff", headers.getFirst("X-Content-Type-Options"));
    }

    @Test
    void leavesDocumentsAloneOtherwise() throws Exception {
        var headers = served(false, "text/html");
        assertNull(headers.getFirst("Content-Security-Policy"));
        assertNull(headers.getFirst("X-Content-Type-Options"));
    }

    private static HttpHeaders served(boolean sandbox, String type) throws Exception {
        var store = mock(DocumentStore.class);
        when(store.get(any())).thenReturn(new ByteArrayInputStream(new byte[0]));
        var api = new DocumentsApi();
        api.setDocumentsService(store);
        ReflectionTestUtils.setField(api, "sandbox", sandbox);
        var document = new Document();
        document.setMetadata(new ResourceMetadata("x", "lab"));
        document.setSpec(new DocumentSpec(type, null, "file", null, 0L, null));
        return api.formatResponseDocumentContent(new MockHttpServletRequest(), new MockHttpServletResponse(), document, null)
                .getHeaders();
    }
}
