package org.chthonios.iac.api;

import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.document.DocumentStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayInputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for reading a document's content while an upload replaces it.
 */
class DocumentsApiReadTest {

    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private DocumentStore store;
    private DocumentsApi api;

    @BeforeEach
    void setUp() {
        store = mock(DocumentStore.class);
        api = spy(new DocumentsApi());
        api.setDocumentsService(store);
    }

    private static Document document(String contentType, long size) {
        var document = new Document();
        document.setMetadata(new ResourceMetadata("a.txt", "ns"));
        document.setSpec(new DocumentSpec(contentType, null, "file", null, size, null));
        return document;
    }

    private void resourcesRead(Document... documents) throws Exception {
        var stubbing = doReturn(documents[0]);
        for (int i = 1; i < documents.length; i++) {
            stubbing = stubbing.doReturn(documents[i]);
        }
        stubbing.when(api).getResource(any(), any(), eq("iac.chthonios.org/v1"), eq("ns"), eq("document"), eq("a.txt"));
    }

    @Test
    void readsAgainWhenTheBytesWereJustReplaced() throws Exception {
        var one = document("text/plain", 3);
        var two = document("text/markdown", 5);
        resourcesRead(one, two);
        when(store.get(one)).thenThrow(new NoSuchFileException("one"));
        when(store.get(two)).thenReturn(new ByteArrayInputStream("two!!".getBytes(StandardCharsets.UTF_8)));

        var result = api.getDocument(request, response, "ns", "a.txt", null);

        assertEquals("two!!", new String(result.getBody().getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        // The headers belong to the resource whose content is returned.
        assertEquals("text/markdown", result.getHeaders().getContentType().toString());
        assertEquals(5, result.getHeaders().getContentLength());
        verify(api, times(2)).getResource(any(), any(), any(), any(), any(), any());
    }

    @Test
    void missingBytesAfterTheSecondReadAreNotFound() throws Exception {
        var one = document("text/plain", 3);
        resourcesRead(one, one);
        when(store.get(any())).thenThrow(new NoSuchFileException("one"));

        assertThrows(ResourceNotFoundException.class, () -> api.getDocument(request, response, "ns", "a.txt", null));
        verify(api, times(2)).getResource(any(), any(), any(), any(), any(), any());
    }

    @Test
    void otherFailuresAreNotRetried() throws Exception {
        var one = document("text/plain", 3);
        resourcesRead(one, one);
        when(store.get(any())).thenThrow(new SocketTimeoutException("store unreachable"));

        assertThrows(SocketTimeoutException.class, () -> api.getDocument(request, response, "ns", "a.txt", null));
        verify(api, times(1)).getResource(any(), any(), any(), any(), any(), any());
    }
}
