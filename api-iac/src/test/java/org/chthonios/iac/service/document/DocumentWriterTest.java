package org.chthonios.iac.service.document;

import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.DocumentStore;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.ResourceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link DocumentWriter}, over a real file store and a mock repository.
 */
@ExtendWith(OutputCaptureExtension.class)
class DocumentWriterTest {

    private static final String TEXT = "text/markdown";

    @TempDir
    Path dir;

    org.chthonios.iac.service.document.DocumentStore documents;
    final MinioStore minio = mock(MinioStore.class);
    ResourceRepository repository;
    DocumentWriter writer;

    ScheduledExecutorService scheduler;

    /** The deletions waiting for the retention to end. */
    final Deque<Runnable> pending = new ArrayDeque<>();

    /** The document the repository holds. */
    Document current;
    /** Other documents that the repository holds. */
    final List<Document> others = new ArrayList<>();
    final DocumentWriter.Save accept = d -> current = d;

    @BeforeEach
    void setUp() throws Exception {
        var file = new DocumentStore("file");
        file.setType("file");
        file.setMatchPattern("stored|default");
        file.setFolder(dir.toString());
        file.setMaxSize(1000);
        var inline = new DocumentStore("default");
        inline.setType("crdb");
        inline.setMaxSize(1000);
        var bucket = new DocumentStore("bucket");
        bucket.setType("minio");
        var registry = mock(ResourceRegistry.class);
        when(registry.convertResourceType((Object) any())).thenAnswer(i -> i.getArgument(0));
        documents = spy(new org.chthonios.iac.service.document.DocumentStore(
                Map.of("file", file, "bucket", bucket, "default", inline), minio, new FileStore(), registry));
        repository = mock(ResourceRepository.class);
        // Like the database, the repository ignores case, and tells an empty namespace from "default".
        when(repository.queryResource(eq("iac.chthonios.org/v1"), eq("Document"), anyString(), anyString())).thenAnswer(i -> {
            for (var other : others) {
                if (other.getMetadata().getNamespace().equals(i.getArgument(2)) && other.getMetadata().getName().equals(i.getArgument(3))) {
                    return other;
                }
            }
            if (current == null || !current.getMetadata().getNamespace().equalsIgnoreCase(i.getArgument(2))
                    || !current.getMetadata().getName().equalsIgnoreCase(i.getArgument(3))) {
                throw new ResourceNotFoundException("none");
            }
            return current;
        });
        when(repository.queryResourceNames(eq("iac.chthonios.org/v1"), eq("Document"), any())).thenAnswer(i ->
                others.stream().map(Document::getMetadata).filter(m -> i.<List<String>>getArgument(2).contains(m.getNamespace())).toList());
        scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.schedule(any(Runnable.class), eq(60_000L), eq(TimeUnit.MILLISECONDS))).thenAnswer(i -> {
            pending.add(i.getArgument(0));
            return null;
        });
        writer = new DocumentWriter(documents, repository, Duration.ofSeconds(60), scheduler);
    }

    /** Ends the retention of everything replaced so far. */
    void endRetention() {
        while (!pending.isEmpty()) {
            pending.remove().run();
        }
    }

    static MultipartFile file(String content) {
        return file("x.md", content);
    }

    static MultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, TEXT, content.getBytes(StandardCharsets.UTF_8));
    }

    static String text(InputStream content) throws IOException {
        try (content) {
            return new String(content.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** A document stored before uploads had content IDs. */
    Document legacyDocument(String namespace, String content) throws IOException {
        var spec = new DocumentSpec();
        spec.setStore("file");
        spec.setPath("");
        var target = dir.resolve(namespace.isEmpty() ? "default" : namespace).resolve("x.md");
        Files.createDirectories(target.getParent());
        Files.writeString(target, content);
        return new Document(new ResourceMetadata("x.md", namespace), spec);
    }

    long storedFiles() throws IOException {
        try (var paths = Files.walk(dir)) {
            return paths.filter(Files::isRegularFile).count();
        }
    }

    @Test
    void aReplacementRemovesTheOldBytes() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        var old = current;
        writer.write(file("two"), "stored", TEXT, null, accept);
        endRetention();
        assertEquals("two", text(documents.get(current)));
        assertFalse(documents.exists(old));
    }

    @Test
    void replacedBytesStayReadableDuringTheRetention() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        var old = current;
        writer.write(file("two"), "stored", TEXT, null, accept);
        assertEquals("one", text(documents.get(old)));
        endRetention();
        assertFalse(documents.exists(old));
        assertEquals("two", text(documents.get(current)));
    }

    @Test
    void anUploadThatFinishesInsideAnotherCannotTakeItsBytes() throws Exception {
        writer.write(file("zero"), "stored", TEXT, null, accept);
        var zero = current;
        // A resource is saved twice. B runs between A's two saves, so it replaces A, and then A is saved again.
        writer.write(file("A"), "stored", TEXT, null, a -> {
            current = a;
            writer.write(file("B"), "stored", TEXT, null, accept);
            return current = a;
        });
        endRetention();
        assertEquals("A", text(documents.get(current)));
        assertFalse(documents.exists(zero));
    }

    @Test
    void aResourceDeletedDuringTheRetentionDoesNotKeepReplacedBytes() throws Exception {
        // With a content ID and without one: no resource is not the same as a resource with no content ID.
        writer.write(file("one"), "stored", TEXT, null, accept);
        var old = current;
        writer.write(file("two"), "stored", TEXT, null, accept);
        current = null;
        endRetention();
        assertFalse(documents.exists(old));

        current = legacyDocument("stored", "one");
        var legacy = current;
        writer.write(file("two"), "stored", TEXT, null, accept);
        current = null;
        endRetention();
        assertFalse(documents.exists(legacy));
    }

    @Test
    void aDocumentFromBeforeThisChangeThatIsStoredAgainKeepsItsBytes() throws Exception {
        current = legacyDocument("stored", "one");
        var legacy = current;
        writer.write(file("two"), "stored", TEXT, null, accept);
        current = legacy;
        endRetention();
        assertEquals("one", text(documents.get(current)));
    }

    @Test
    void replacedBytesAreKeptWhenTheRepositoryCannotBeRead() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        var old = current;
        writer.write(file("two"), "stored", TEXT, null, accept);
        doThrow(new IOException("down")).when(repository).queryResource(any(), any(), any(), any());
        endRetention();
        assertEquals("one", text(documents.get(old)));
    }

    @Test
    void failingToScheduleIsNotAFailedUpload() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any())).thenThrow(new RejectedExecutionException("stopped"));
        var result = writer.write(file("two"), "stored", TEXT, null, accept);
        assertSame(current, result);
        assertEquals("two", text(documents.get(current)));
    }

    @Test
    void pendingDeletionsDoNotDelayShutdown() throws Exception {
        // A Spring context cached by another test class may have a thread of the same name.
        var others = Thread.getAllStackTraces().keySet();
        var own = new DocumentWriter(documents, repository, Duration.ofHours(1));
        own.write(file("one"), "stored", TEXT, null, accept);
        own.write(file("two"), "stored", TEXT, null, accept);
        var thread = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().equals("replaced-documents") && !others.contains(t)).findFirst().orElseThrow();
        assertTrue(thread.isDaemon());
        own.destroy();
        assertTrue(thread.join(Duration.ofSeconds(10)));
        assertEquals("two", text(documents.get(current)));
    }

    @Test
    void aReplacementIsFoundWhateverItsCaseOrPath() throws Exception {
        writer.write(file("a/X.md", "one"), "stored", TEXT, null, accept);
        writer.write(file("b/x.md", "two"), "stored", TEXT, null, accept);
        endRetention();
        assertEquals("two", text(documents.get(current)));
        assertEquals(1, storedFiles());

        current = null;
        writer.write(file("three"), null, TEXT, null, accept);
        writer.write(file("four"), "", TEXT, null, accept);
        endRetention();
        assertEquals("four", text(documents.get(current)));
        assertEquals(2, storedFiles());
    }

    @Test
    void aRefusedUploadChangesNothing() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        assertThrows(UnauthorisedAccessException.class, () -> writer.write(file("two"), "stored", TEXT, null,
                d -> { throw new UnauthorisedAccessException("no"); }));
        assertEquals("one", text(documents.get(current)));
        endRetention();
        assertEquals("one", text(documents.get(current)));
        assertEquals(1, storedFiles());
    }

    @Test
    void aRefusedFirstUploadLeavesNothing() throws Exception {
        assertThrows(UnauthorisedAccessException.class, () -> writer.write(file("one"), "stored", TEXT, null,
                d -> { throw new UnauthorisedAccessException("no"); }));
        endRetention();
        assertEquals(0, storedFiles());
    }

    @Test
    void aRefusedUploadKeepsADocumentFromBeforeThisChange() throws Exception {
        current = legacyDocument("stored", "one");
        assertThrows(UnauthorisedAccessException.class, () -> writer.write(file("two"), "stored", TEXT, null,
                d -> { throw new UnauthorisedAccessException("no"); }));
        endRetention();
        assertEquals("one", text(documents.get(current)));
        assertEquals(1, storedFiles());
    }

    @Test
    void bytesTheSavedResourcePointsToAreKept() throws Exception {
        assertThrows(IllegalStateException.class, () -> writer.write(file("one"), "stored", TEXT, null,
                d -> { current = d; throw new IllegalStateException("event not published"); }));
        endRetention();
        assertEquals("one", text(documents.get(current)));
    }

    @Test
    void aSaveThatTakesEffectAfterItFailedKeepsItsBytes() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        var late = new Document[1];
        assertThrows(IllegalStateException.class, () -> writer.write(file("two"), "stored", TEXT, null,
                d -> { late[0] = d; throw new IllegalStateException("connection lost while waiting for a lock"); }));
        current = late[0];
        endRetention();
        assertEquals("two", text(documents.get(current)));
    }

    @Test
    void theNewBytesAreKeptWhenTheRepositoryCannotBeRead() throws Exception {
        var refusal = new IllegalStateException("connection lost");
        var thrown = assertThrows(IllegalStateException.class, () -> writer.write(file("one"), "stored", TEXT, null, d -> {
            current = d;
            doThrow(new IOException("still lost")).when(repository).queryResource(any(), any(), any(), any());
            throw refusal;
        }));
        assertSame(refusal, thrown);
        endRetention();
        assertEquals("one", text(documents.get(current)));
    }

    @Test
    void nothingIsWrittenWhenTheRepositoryCannotBeReadFirst() throws Exception {
        doThrow(new IOException("down")).when(repository).queryResource(any(), any(), any(), any());
        assertThrows(IOException.class, () -> writer.write(file("one"), "stored", TEXT, null, accept));
        assertEquals(0, storedFiles());
    }

    @Test
    void failingToRemoveRefusedBytesKeepsTheRefusal() throws Exception {
        var refusal = new UnauthorisedAccessException("no");
        when(scheduler.schedule(any(Runnable.class), anyLong(), any())).thenThrow(new RejectedExecutionException("stopped"));
        assertSame(refusal, assertThrows(UnauthorisedAccessException.class,
                () -> writer.write(file("one"), "stored", TEXT, null, d -> { throw refusal; })));
    }

    @Test
    void aFailedRemovalIsLoggedWithTheStoreAndPath(CapturedOutput output) throws Exception {
        writer.write(file("some/folder/x.md", "one"), "stored", TEXT, null, accept);
        var old = current;
        writer.write(file("two"), "stored", TEXT, null, accept);
        doThrow(new IOException("busy")).when(documents).delete(any());
        endRetention();
        var logged = output.getAll().lines().filter(l -> l.contains(old.getSpec().getContentId())).findFirst().orElseThrow();
        assertTrue(logged.contains("stored/x.md") && logged.contains("store file") && logged.contains("path some/folder/"), logged);
    }

    @Test
    void theBytesOfADeletedDocumentAreRemovedAfterTheRetention() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        var deleted = current;
        current = null;
        writer.removeDeleted(deleted);
        assertTrue(documents.exists(deleted));
        endRetention();
        assertFalse(documents.exists(deleted));
    }

    @Test
    void theBytesOfADocumentThatWasNotDeletedAreKept() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        writer.removeDeleted(current);
        endRetention();
        assertEquals("one", text(documents.get(current)));
    }

    @Test
    void anUploadAfterADeleteKeepsItsBytes() throws Exception {
        for (var first : new Document[] {null, legacyDocument("stored", "one")}) {
            current = first;
            if (first == null) {
                writer.write(file("one"), "stored", TEXT, null, accept);
            }
            var deleted = current;
            current = null;
            writer.removeDeleted(deleted);
            writer.write(file("two"), "stored", TEXT, null, accept);
            endRetention();
            assertEquals("two", text(documents.get(current)));
            assertFalse(documents.exists(deleted));
        }
    }

    @Test
    void failingToScheduleIsNotAFailedDelete() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any())).thenThrow(new RejectedExecutionException("stopped"));
        writer.removeDeleted(current);
        assertEquals("one", text(documents.get(current)));
    }

    @Test
    void deletingAnOldDocumentKeepsBytesSharedByTheEmptyAndDefaultNamespaces() throws Exception {
        var deleted = legacyDocument("", "one");
        current = legacyDocument("default", "one");
        writer.removeDeleted(deleted);
        endRetention();
        assertEquals("one", text(documents.get(current)));
    }

    @Test
    void deletingADocumentKeepsBytesThatItsCopyInTheOtherDefaultNamespacePointsTo() throws Exception {
        // YAML exported from one and applied to the other has the same content ID, so the same key.
        writer.write(file("one"), "default", TEXT, null, accept);
        var deleted = new Document(new ResourceMetadata("x.md", ""), current.getSpec());
        writer.removeDeleted(deleted);
        endRetention();
        assertEquals("one", text(documents.get(current)));
    }

    /** Another document whose old content is in the file of x.md, as its name was decoded. */
    private Document decodedToTheSameFile(String namespace, String store) {
        var spec = new DocumentSpec();
        spec.setStore(store);
        return new Document(new ResourceMetadata("%78.md", namespace), spec);
    }

    @Test
    void oldBytesThatAnotherNameIsDecodedToAreKept() throws Exception {
        current = legacyDocument("stored", "one");
        var legacy = current;
        var other = decodedToTheSameFile("stored", "file");
        var inline = decodedToTheSameFile("stored", "default");
        inline.getMetadata().setName("x%2Emd");
        others.addAll(List.of(inline, other));
        writer.write(file("two"), "stored", TEXT, null, accept);
        endRetention();
        assertEquals("one", text(documents.get(other)));

        current = null;
        writer.removeDeleted(legacy);
        endRetention();
        assertEquals("one", text(documents.get(other)));

        // Other documents are no reason to keep it: one with a content ID, and one with a file of its own.
        other.getSpec().setContentId(FileStoreTest.ID_1);
        var own = decodedToTheSameFile("stored", "file");
        own.getMetadata().setName("y+z.md");
        Files.writeString(dir.resolve("stored/y z.md"), "own");
        others.add(own);
        writer.removeDeleted(legacy);
        endRetention();
        assertFalse(documents.exists(legacy));
        // Only a document whose name can be decoded to the file's is loaded.
        verify(repository, never()).queryResource(any(), any(), any(), eq("y+z.md"));
    }

    @Test
    void onlyOldContentInAFileStoreIsLookedForInOtherDocuments() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        writer.write(file("two"), "stored", TEXT, null, accept);
        endRetention();
        assertEquals(1, storedFiles());

        // A MinIO store never decoded names.
        var spec = new DocumentSpec();
        spec.setStore("bucket");
        writer.removeDeleted(new Document(new ResourceMetadata("old.md", "stored"), spec));
        writer.removeDeleted(new Document(new ResourceMetadata("shared.md", ""), spec));
        others.add(new Document(new ResourceMetadata("shared.md", "default"), spec));
        endRetention();
        verify(minio, times(1)).removeDocument(any(), any());
        verify(minio).removeDocument(any(), argThat(d -> d.getMetadata().getName().equals("old.md")));
        verify(repository, never()).queryResourceNames(any(), any(), any());
    }

    @Test
    void oldBytesAreKeptWhenTheOtherDocumentsCannotBeRead() throws Exception {
        current = legacyDocument("stored", "one");
        var legacy = current;
        doThrow(new IOException("down")).when(repository).queryResourceNames(any(), any(), any());
        writer.write(file("two"), "stored", TEXT, null, accept);
        endRetention();
        assertEquals("one", text(documents.get(legacy)));
    }

    @Test
    void oldBytesThatANameInTheOtherDefaultNamespaceIsDecodedToAreKept() throws Exception {
        var deleted = legacyDocument("", "one");
        var other = decodedToTheSameFile("default", "file");
        others.add(other);
        writer.removeDeleted(deleted);
        endRetention();
        assertEquals("one", text(documents.get(other)));
    }

    @Test
    void aDocumentFromBeforeThisChangeCanBeReplaced() throws Exception {
        current = legacyDocument("stored", "one");
        var legacy = current;
        writer.write(file("two"), "stored", TEXT, null, accept);
        endRetention();
        assertEquals("two", text(documents.get(current)));
        assertFalse(documents.exists(legacy));
    }

    @Test
    void oldBytesSharedByTheEmptyAndDefaultNamespacesAreKept() throws Exception {
        // Two resources, but before content IDs both kept their content at default/x.md.
        var unnamed = legacyDocument("", "one");
        current = legacyDocument("default", "one");
        writer.write(file("two"), "default", TEXT, null, accept);
        // The other resource is looked for when the retention ends, not when the upload is made.
        doReturn(unnamed).when(repository).queryResource("iac.chthonios.org/v1", "Document", "", "x.md");
        endRetention();
        assertEquals("two", text(documents.get(current)));
        assertEquals("one", text(documents.get(unnamed)));
    }

    @Test
    void oldBytesInTheDefaultNamespaceAreRemovedWhenNotShared() throws Exception {
        current = legacyDocument("", "one");
        var legacy = current;
        writer.write(file("two"), null, TEXT, null, accept);
        endRetention();
        assertEquals("two", text(documents.get(current)));
        assertFalse(documents.exists(legacy));
    }

    @Test
    void failingToRemoveOldBytesIsNotAFailedUpload() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        doThrow(new IOException("busy")).when(documents).delete(any());
        var result = writer.write(file("two"), "stored", TEXT, null, accept);
        endRetention();
        verify(documents, times(1)).delete(any());
        assertSame(current, result);
        assertEquals("two", text(documents.get(current)));
    }

    @Test
    void anInlineDocumentIsNeverDeletedFromAStore() throws Exception {
        writer.write(file("one"), "elsewhere", TEXT, "UTF-8", accept);
        writer.write(file("two"), "elsewhere", TEXT, "UTF-8", accept);
        assertThrows(UnauthorisedAccessException.class, () -> writer.write(file("three"), "elsewhere", TEXT, "UTF-8",
                d -> { throw new UnauthorisedAccessException("no"); }));
        endRetention();
        assertEquals("two", text(documents.get(current)));
        assertTrue(documents.exists(current));
        verify(documents, never()).delete(any());
    }

    @Test
    void anUploadIsBeingWrittenOnlyWhileItIsSaved() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, d -> {
            // The save works on a copy of the document, so it is the content ID that counts.
            var copy = new Document(new ResourceMetadata("x.md", "stored"), new DocumentSpec());
            copy.getSpec().setContentId(d.getSpec().getContentId());
            assertTrue(writer.isWriting(d));
            assertTrue(writer.isWriting(copy));
            return current = d;
        });
        assertFalse(writer.isWriting(current));
    }

    @Test
    void anUploadIsNotBeingWrittenAfterASaveThatThrows() throws Exception {
        var refused = new Document[1];
        assertThrows(UnauthorisedAccessException.class, () -> writer.write(file("one"), "stored", TEXT, null, d -> {
            refused[0] = d;
            assertTrue(writer.isWriting(d));
            throw new UnauthorisedAccessException("no");
        }));
        assertFalse(writer.isWriting(refused[0]));
    }

    @Test
    void onlyTheUploadBeingSavedIsBeingWritten() throws Exception {
        writer.write(file("one"), "stored", TEXT, null, accept);
        var one = current;
        writer.write(file("two"), "stored", TEXT, null, d -> {
            assertFalse(writer.isWriting(one));
            // An overlapping upload that ends doesn't end this one.
            writer.write(file("y.md", "three"), "stored", TEXT, null, other -> {
                assertTrue(writer.isWriting(d));
                return other;
            });
            assertTrue(writer.isWriting(d));
            return current = d;
        });
    }

    @Test
    void aDocumentWithoutAContentIdIsNeverBeingWritten() throws Exception {
        assertFalse(writer.isWriting(legacyDocument("stored", "one")));
        assertFalse(writer.isWriting(new Document(new ResourceMetadata("x.md", "stored"), null)));
        writer.write(file("one"), "elsewhere", TEXT, "UTF-8", d -> {
            assertFalse(writer.isWriting(d));
            return current = d;
        });
    }

    @Test
    void replacingADocumentThatPointedAtAnotherKeepsTheOther() throws Exception {
        Files.createDirectories(dir.resolve("stored"));
        Files.writeString(dir.resolve("stored/ax.md"), "other");
        var spec = new DocumentSpec();
        spec.setStore("file");
        spec.setPath("a");
        current = new Document(new ResourceMetadata("x.md", "stored"), spec);
        writer.write(file("one"), "stored", TEXT, null, accept);
        endRetention();
        assertEquals("one", text(documents.get(current)));
        assertEquals("other", Files.readString(dir.resolve("stored/ax.md")));
    }
}
