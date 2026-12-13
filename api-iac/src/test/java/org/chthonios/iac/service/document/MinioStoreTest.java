package org.chthonios.iac.service.document;

import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.ErrorResponse;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.NoSuchFileException;

import static org.chthonios.iac.service.document.DocumentLocationTest.document;
import static org.chthonios.iac.service.document.FileStoreTest.ID_1;
import static org.chthonios.iac.service.document.FileStoreTest.file;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link MinioStore}, against a mock client.
 */
class MinioStoreTest {

    MinioClient client = mock(MinioClient.class);
    MinioStore minio = spy(new MinioStore());
    DocumentStore store = new DocumentStore();
    Document d = document("docs", "", "x.md", ID_1);

    @BeforeEach
    void setUp() throws Exception {
        store.setBucket("bucket");
        d.getSpec().setContentType("text/markdown");
        doReturn(client).when(minio).getMinioClient(any());
    }

    static ErrorResponseException error(String code) {
        return new ErrorResponseException(new ErrorResponse(code, "m", "bucket", "o", "r", "id", "host"), null, null);
    }

    @Test
    void everyOperationUsesTheDocumentsOwnKey() throws Exception {
        var key = "docs/x.md.content-" + ID_1;
        minio.putDocument(store, file("one"), d);
        minio.getDocument(store, d);
        minio.removeDocument(store, d);
        minio.exists(store, d);
        verify(client).putObject(argThat((PutObjectArgs a) -> a.object().equals(key)));
        verify(client).getObject(argThat((GetObjectArgs a) -> a.object().equals(key)));
        verify(client).removeObject(argThat((RemoveObjectArgs a) -> a.object().equals(key)));
        verify(client).statObject(argThat((StatObjectArgs a) -> a.object().equals(key)));
    }

    @Test
    void aMissingObjectIsReportedLikeAMissingFile() throws Exception {
        when(client.getObject(any())).thenThrow(error("NoSuchKey"));
        when(client.statObject(any())).thenThrow(error("NoSuchKey"));
        assertThrows(NoSuchFileException.class, () -> minio.getDocument(store, d));
        assertFalse(minio.exists(store, d));
    }

    @Test
    void anObjectThatIsThereExists() throws Exception {
        assertTrue(minio.exists(store, d));
    }

    @Test
    void otherFailuresAreNotHidden() throws Exception {
        when(client.getObject(any())).thenThrow(error("AccessDenied"));
        when(client.statObject(any())).thenThrow(error("AccessDenied"));
        when(client.putObject(any(PutObjectArgs.class))).thenThrow(new IOException("down"));
        assertThrows(ErrorResponseException.class, () -> minio.getDocument(store, d));
        assertThrows(ErrorResponseException.class, () -> minio.exists(store, d));
        assertThrows(IOException.class, () -> minio.putDocument(store, file("one"), d));
    }

    @Test
    void anOldDocumentWithALeadingSeparatorIsReadWhereTheClientWroteIt() throws Exception {
        // The client dropped the separator from the key, and didn't change names.
        var old = document("docs", "/abs/", "C++ a%20b.md", null);
        minio.getDocument(store, old);
        minio.exists(store, old);
        verify(client).getObject(argThat((GetObjectArgs a) -> a.object().equals("docs/abs/C++ a%20b.md")));
        verify(client).statObject(argThat((StatObjectArgs a) -> a.object().equals("docs/abs/C++ a%20b.md")));
        assertThrows(BadRequestException.class, () -> minio.getDocument(store, document("docs", "/../other/", "x.md", null)));
        assertThrows(BadRequestException.class, () -> minio.getDocument(store, document("docs", "/abs/", "x.md", ID_1)));
        assertThrows(BadRequestException.class, () -> minio.getDocument(store, document("docs", "/", "x.md.content-" + ID_1, null)));
        assertThrows(BadRequestException.class, () -> minio.removeDocument(store, old));
    }
}
