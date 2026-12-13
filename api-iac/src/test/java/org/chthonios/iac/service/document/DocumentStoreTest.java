package org.chthonios.iac.service.document;

import org.chthonios.iac.model.core.DocumentStore;
import org.chthonios.iac.service.ResourceRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for the {@link org.chthonios.iac.service.document.DocumentStore} facade, over a real file store.
 */
class DocumentStoreTest {

    @TempDir
    Path dir;

    org.chthonios.iac.service.document.DocumentStore documents;

    @BeforeEach
    void setUp() {
        var file = new DocumentStore("file");
        file.setType("file");
        file.setMatchPattern("stored");
        file.setFolder(dir.toString());
        file.setMaxSize(1000);
        var inline = new DocumentStore("default");
        inline.setType("crdb");
        inline.setMaxSize(1000);
        var registry = mock(ResourceRegistry.class);
        try {
            when(registry.convertResourceType((Object) any())).thenAnswer(i -> i.getArgument(0));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        documents = new org.chthonios.iac.service.document.DocumentStore(
                Map.of("file", file, "default", inline), mock(MinioStore.class), new FileStore(), registry);
    }

    static MultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/markdown", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aStoredDocumentRecordsItsIdAndHash() throws Exception {
        var a = documents.put(file("x.md", "one"), "stored", "text/markdown", null);
        var b = documents.put(file("x.md", "one"), "stored", "text/markdown", null);
        assertEquals("7692c3ad3540bb803c020b3aee66cd8887123234ea0c6e7143c0add73ff431ed", a.getSpec().getSha256());
        assertNotNull(a.getSpec().getContentId());
        assertNotEquals(a.getSpec().getContentId(), b.getSpec().getContentId());
        assertTrue(documents.exists(a) && documents.exists(b));
        assertTrue(documents.isExternal(a));
        assertNull(a.getSpec().getData());
    }

    @Test
    void aStoredDocumentIsDeletedFromItsOwnKeyOnly() throws Exception {
        var a = documents.put(file("x.md", "one"), "stored", "text/markdown", null);
        var b = documents.put(file("x.md", "two"), "stored", "text/markdown", null);
        documents.delete(a);
        assertFalse(documents.exists(a));
        assertTrue(documents.exists(b));
    }

    @Test
    void aFailedWriteThrows() throws Exception {
        var broken = new MockMultipartFile("file", "x.md", "text/markdown", new byte[] {1}) {
            @Override
            public java.io.InputStream getInputStream() throws java.io.IOException {
                throw new java.io.IOException("disk full");
            }
        };
        assertThrows(java.io.IOException.class, () -> documents.put(broken, "stored", "text/markdown", null));
    }

    @Test
    void anInlineDocumentGainsOnlyTheHash() throws Exception {
        var d = documents.put(file("x.md", "one"), "elsewhere", "text/markdown", "UTF-8");
        assertNull(d.getSpec().getContentId());
        assertEquals("one", d.getSpec().getData());
        assertEquals("7692c3ad3540bb803c020b3aee66cd8887123234ea0c6e7143c0add73ff431ed", d.getSpec().getSha256());
        assertFalse(documents.isExternal(d));
        assertTrue(documents.exists(d));
    }

    @Test
    void aFileNamedLikeAnotherDocumentsKeyCanBeUploaded() throws Exception {
        var a = documents.put(file("x.md", "one"), "stored", "text/markdown", null);
        var b = documents.put(file("x.md.content-" + a.getSpec().getContentId(), "two"), "stored", "text/markdown", null);
        documents.delete(b);
        assertFalse(documents.exists(b));
        assertTrue(documents.exists(a));
    }

    @Test
    void deletingADocumentWithAnInvalidLocationTouchesNoFile() throws Exception {
        var a = documents.put(file("x.md", "one"), "stored", "text/markdown", null);
        documents.delete(DocumentLocationTest.document("stored", "", "x.md.content-" + a.getSpec().getContentId(), null));
        documents.delete(DocumentLocationTest.document("stored", "../stored/", "x.md", a.getSpec().getContentId()));
        assertTrue(documents.exists(a));
    }

    @Test
    void anOldDocumentWithALeadingSeparatorIsReadButNeverDeleted() throws Exception {
        var stored = dir.resolve("stored/abs/x y.md");
        Files.createDirectories(stored.getParent());
        Files.writeString(stored, "old");
        var old = DocumentLocationTest.document("stored", "/abs/", "x+y.md", null);
        assertTrue(documents.hasValidLocation(old));
        assertTrue(documents.exists(old));
        documents.delete(old);
        assertTrue(Files.exists(stored));
        assertFalse(documents.hasValidLocation(DocumentLocationTest.document("stored", "/%2e%2e/", "x.md", null)));
        assertFalse(documents.hasValidLocation(DocumentLocationTest.document("stored", "/abs/", "x.md", FileStoreTest.ID_1)));
    }
}
