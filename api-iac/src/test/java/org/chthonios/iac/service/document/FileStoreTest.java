package org.chthonios.iac.service.document;

import org.chthonios.iac.model.core.DocumentStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import static org.chthonios.iac.service.document.DocumentLocationTest.document;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link FileStore}.
 */
class FileStoreTest {

    static final String ID_1 = "0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11";
    static final String ID_2 = "7c1d9e10-6b2a-4c35-8f44-2d3e4f5a6b7c";

    @TempDir
    Path dir;

    FileStore files = new FileStore();
    DocumentStore store;

    @BeforeEach
    void setUp() {
        store = new DocumentStore();
        store.setFolder(dir.toString());
    }

    static MultipartFile file(String content) {
        return new MockMultipartFile("file", "x.md", "text/plain", content.getBytes(StandardCharsets.UTF_8));
    }

    static String text(InputStream in) throws IOException {
        try (in) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** A file whose stream gives three bytes, then fails. */
    static MultipartFile brokenFile() {
        return new MockMultipartFile("file", "x.md", "text/plain", new byte[0]) {
            @Override
            public InputStream getInputStream() {
                return new InputStream() {
                    int n;

                    @Override
                    public int read() throws IOException {
                        if (n++ < 3) {
                            return 'a';
                        }
                        throw new IOException("disk full");
                    }
                };
            }
        };
    }

    @Test
    void writesThenReadsThenDeletes() throws Exception {
        var d = document("docs", "a/", "x.md", ID_1);
        assertFalse(files.exists(store, d));
        files.writeFile(store, file("one"), d);
        assertTrue(files.exists(store, d));
        assertEquals("one", text(files.readFile(store, d)));
        files.deleteFile(store, d);
        assertFalse(files.exists(store, d));
        files.deleteFile(store, d); // deleting again is harmless
    }

    @Test
    void twoUploadsOfOneNameDoNotTouchEachOther() throws Exception {
        files.writeFile(store, file("one"), document("docs", "", "x.md", ID_1));
        files.writeFile(store, file("two"), document("docs", "", "x.md", ID_2));
        assertEquals("one", text(files.readFile(store, document("docs", "", "x.md", ID_1))));
        assertEquals("two", text(files.readFile(store, document("docs", "", "x.md", ID_2))));
    }

    @Test
    void aDocumentWithoutAnIdIsReplacedInPlace() throws Exception {
        var d = document("docs", "", "x.md", null);
        files.writeFile(store, file("one"), d);
        files.writeFile(store, file("two"), d);
        assertEquals("two", text(files.readFile(store, d)));
    }

    @Test
    void aSecondWriteToTheSameKeyIsRefused() throws Exception {
        var d = document("docs", "", "x.md", ID_1);
        files.writeFile(store, file("one"), d);
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> files.writeFile(store, file("two"), d));
        assertEquals("one", text(files.readFile(store, d)));
    }

    @Test
    void aMissingFileIsReported() {
        assertThrows(NoSuchFileException.class, () -> files.readFile(store, document("docs", "", "gone.md", ID_1)));
    }

    @Test
    void aFailedWriteThrowsAndLeavesNothing() throws Exception {
        var d = document("docs", "", "x.md", ID_1);
        assertThrows(IOException.class, () -> files.writeFile(store, brokenFile(), d));
        assertFalse(files.exists(store, d));
    }

    @Test
    void aFailedForceThrowsAndLeavesNothing() throws Exception {
        var failing = new FileStore() {
            @Override
            void force(java.nio.channels.FileChannel channel) throws IOException {
                throw new IOException("sync failed");
            }
        };
        var d = document("docs", "", "x.md", ID_1);
        assertThrows(IOException.class, () -> failing.writeFile(store, file("one"), d));
        assertFalse(files.exists(store, d));
    }

    @Test
    void aRefusedWriteNeverDeletesTheExistingFile() throws Exception {
        var d = document("docs", "", "x.md", ID_1);
        files.writeFile(store, file("one"), d);
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> files.writeFile(store, brokenFile(), d));
        assertEquals("one", text(files.readFile(store, d)));
    }
}
