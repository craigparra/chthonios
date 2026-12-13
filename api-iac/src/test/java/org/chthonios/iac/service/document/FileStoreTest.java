package org.chthonios.iac.service.document;

import org.apache.camel.CamelContext;
import org.apache.camel.impl.DefaultCamelContext;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import static org.chthonios.iac.service.document.DocumentLocationTest.document;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Tests for {@link FileStore}.
 */
class FileStoreTest {

    static final String ID_1 = "0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11";
    static final String ID_2 = "7c1d9e10-6b2a-4c35-8f44-2d3e4f5a6b7c";

    static CamelContext camel;

    @TempDir
    Path dir;

    FileStore files = new FileStore();
    DocumentStore store;

    @BeforeAll
    static void startCamel() {
        camel = new DefaultCamelContext();
        camel.start();
    }

    @AfterAll
    static void stopCamel() {
        camel.stop();
    }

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

    /** Writes a file as this store did before content IDs, through a Camel file URI. */
    static void writeTheOldWay(String folder, String namespace, String path, String name, String content) {
        try (var producer = camel.createProducerTemplate()) {
            producer.sendBody("file:%s/%s/%s?fileName=%s".formatted(folder, namespace, path, name), content);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Puts a file in the store's folder, and returns its path. */
    Path put(String location, String content) throws IOException {
        var target = dir.resolve(location);
        Files.createDirectories(target.getParent());
        return Files.writeString(target, content);
    }

    void assertNotReadable(Document document) {
        try {
            assertFalse(files.exists(store, document));
            files.readFile(store, document).close();
        } catch (NoSuchFileException | BadRequestException expected) {
            return;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("The document was read");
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

    @ParameterizedTest
    @CsvSource(quoteCharacter = '"', value = {
            "'',C++ notes.txt,C   notes.txt", "'',a%20b.txt,a b.txt", "'',a+b.txt,a b.txt", "'',a%2Bb.txt,a b.txt",
            "'',a%2520b.txt,a%20b.txt", "'',100%.txt,100%.txt", "'',%E4%BD%A0%zz.txt,你%zz.txt",
            "su%20b/,f.txt,su b/f.txt", "su+b/,f+.txt,su+b/f .txt", "c%2Bd/,f.txt,c+d/f.txt",
            "a%2520b/,f.txt,a b/f.txt", "a%2Fb/,f.txt,a/b/f.txt", "a\\b/,f.txt,a/b/f.txt", "a%3Fb/,f.txt,a/f.txt",
            "a%253Fb/,f.txt,a/f.txt", "a/.%3F/,f.txt,a/f.txt", "/abs/,f.txt,abs/f.txt", "./dot/,f.txt,dot/f.txt", "a/./b/,f.txt,a/b/f.txt"})
    void aDocumentFromBeforeContentIdsIsReadWhereCamelWroteIt(String path, String name, String location) throws Exception {
        path = path.equals("''") ? "" : path;
        writeTheOldWay(dir.toString(), "docs", path, name, "old");
        assertTrue(Files.exists(dir.resolve("docs").resolve(location)), "where Camel wrote it");
        var d = document("docs", path, name, null);
        assertTrue(files.exists(store, d));
        assertEquals("old", text(files.readFile(store, d)));
    }

    @Test
    void theStoresFolderWasDecodedToo() throws Exception {
        store.setFolder(dir + "/my%20store");
        writeTheOldWay(store.getFolder(), "docs", "", "x.md", "old");
        assertTrue(Files.exists(dir.resolve("my store/docs/x.md")));
        assertEquals("old", text(files.readFile(store, document("docs", "", "x.md", null))));
    }

    @Test
    void theLiteralNameComesFirst() throws Exception {
        put("docs/a b.txt", "decoded");
        put("docs/a+b.txt", "literal");
        assertEquals("literal", text(files.readFile(store, document("docs", "", "a+b.txt", null))));
    }

    @Test
    void aNameTooLongForTheFileSystemWasShorterWhenDecoded() throws Exception {
        var name = "%E4%BD%A0".repeat(40) + ".txt";
        writeTheOldWay(dir.toString(), "docs", "", name, "old");
        assertEquals("old", text(files.readFile(store, document("docs", "", name, null))));
    }

    @Test
    void anOldLocationThatCannotBeCheckedIsNotMissing() throws Exception {
        var old = put("docs/su b/x.md", "old").getParent();
        Files.setPosixFilePermissions(old, Set.of());
        try {
            assumeFalse(Files.isExecutable(old), "this user can read every folder");
            assertThrows(AccessDeniedException.class, () -> files.readFile(store, document("docs", "su%20b/", "x.md", null)));
        } finally {
            Files.setPosixFilePermissions(old, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void aDeleteNeverReachesADecodedName() throws Exception {
        var shared = put("docs/a b.txt", "old");
        files.deleteFile(store, document("docs", "", "a+b.txt", null));
        assertTrue(Files.exists(shared));
    }

    @Test
    void aDocumentWithAnIdIsOnlyReadAtItsOwnKey() throws Exception {
        put("docs/a b.txt", "old");
        put("docs/a b.txt.content-" + ID_1, "other");
        assertNotReadable(document("docs", "", "a+b.txt", ID_1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"%2e%2e/other/", "%252e%252e/other/", "a%2F..%2F..%2Fother/", "..%2Fother/", "..\\other/",
            "%2E%2E%5Cother/", "/../other/", "//%2e%2e/other/", "./../other/", "a/../../other/", "../other/", "../../"})
    void aDecodedPathCannotLeaveTheNamespace(String path) throws Exception {
        put("other/x.md", "secret");
        Files.createDirectories(dir.resolve("docs/a"));
        assertNotReadable(document("docs", path, "x.md", null));
    }

    @Test
    void aDecodedPathCannotUseDotDotInsideTheNamespaceEither() throws Exception {
        put("docs/b/x.md", "one");
        Files.createDirectories(dir.resolve("docs/a"));
        assertNotReadable(document("docs", "a/%2e%2e/b/", "x.md", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"..%2Fother%2Fx.md", "%2e%2e%2fother%2fx.md", "..%5Cother%5Cx.md", "a%2Fb.txt", "a\\b.txt",
            "%2e%2e", "%2E", "x%00.md", "%2F"})
    void aDecodedNameStaysAName(String name) throws Exception {
        put("other/x.md", "secret");
        put("docs/a/b.txt", "another document");
        assertNotReadable(document("docs", "", name, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"othe%72", "%2e%2e/outside", "../outside", ".."})
    void aNamespaceIsNotDecoded(String namespace) throws Exception {
        put("other/a b.md", "secret");
        put("a b.md", "secret");
        assertNotReadable(document(namespace, "", "a+b.md", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"x.md.content%2D", "x.md%2Econtent-", "%78.md.content-", "X.MD.CONTENT%2d", "x.md%2econtent%2D"})
    void aDecodedNameCannotBeTheKeyOfAnotherDocument(String prefix) throws Exception {
        files.writeFile(store, file("one"), document("docs", "", "x.md", ID_1));
        assertNotReadable(document("docs", "", prefix + ID_1, null));
        assertNotReadable(document("docs", "/", prefix + ID_1, null));
        assertNotReadable(document("docs", "", prefix + ID_1.replace("-", "%2d"), null));
    }
}
