# Reliable Document Writes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A refused, failed or repeated document upload never damages the document already stored, and a failed write is never reported as a success.

**Architecture:** Each upload to a file or MinIO store writes its bytes to a key of its own (path, name and an upload ID). Saving the `Document` resource, which records that ID and a SHA-256, makes the new bytes current. The replaced bytes are deleted only after that. A new `DocumentWriter` owns the order of steps, so it can be tested without HTTP.

**Tech Stack:** Java 25, Spring Boot 4, MinIO client 8.6.0, JUnit 5, Mockito, Maven.

**Spec:** `chthonios-context-agents/docs/superpowers/specs/2026-12-13-agent-kit-design.md`, section "Reliable document writes".

## Global Constraints

- Work in the `chthonios` repository on a branch `reliable-document-writes`, not on `main`.
- Documents stored before this change have no recorded ID. They are read, replaced and deleted at their old location. Nothing is migrated.
- Never use the content hash as a storage key. Two uploads of the same content must not share bytes.
- No rename of stored bytes.
- Every store throws when a write fails.
- Documents in the default store keep their bytes in the resource. They gain only the hash.
- The tests need no Docker.
- Run one test class with `mvn -q test -pl api-iac -am -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false`.
- Commit only the files each task names: the working tree holds unrelated changes. End commit messages with the attribution line the session gives.

## Review Focus

1. The resource is saved but something after it fails, such as publishing the event. The new bytes must be kept, because the resource now points to them. (Task 3)
2. Someone re-applies a document's YAML from an older export, or without the new fields. Its content must still be readable. (Task 4)
3. A file name or `spec.path` containing `..`. It must be rejected, and nothing outside the namespace's folder read, written or deleted. (Task 1)
4. The disk or bucket fails partway through a write. The upload must fail, the old document stay readable, and no partial file remain. (Task 1)
5. The stored bytes are missing altogether. The download must return 404, not a 500 or an empty 200. (Task 5)

---

## File Structure

| File (under `api-iac/src/main/java/org/chthonios/iac/`) | Responsibility |
|---|---|
| `model/core/DocumentSpec.java` | Gains `contentId` and `sha256` |
| `service/document/DocumentLocation.java` (new) | Where a document's bytes are, inside a store |
| `service/document/FileStore.java` | Write, read, delete and check existence on disk, with `java.nio.file` in place of Camel |
| `service/document/MinioStore.java` | The same four operations on a bucket |
| `service/document/DocumentStore.java` | Chooses the store, assigns the ID, computes the hash |
| `service/document/DocumentWriter.java` (new) | The order of an upload: write, save, clean up |
| `service/controller/DocumentContentController.java` (new) | Keeps a stored document's content fields when its YAML is re-applied |
| `api/DocumentsApi.java` | Uses `DocumentWriter`, and retries a read once |

---

### Task 1: Locations and the file store

**Files:**
- Modify: `model/core/DocumentSpec.java`, `service/document/FileStore.java`, `service/document/DocumentStore.java`
- Create: `service/document/DocumentLocation.java`
- Test: `api-iac/src/test/java/org/chthonios/iac/service/document/DocumentLocationTest.java`, `FileStoreTest.java` (same folder)

**Interfaces:**
- Produces:
  - `DocumentSpec`: `public String contentId; public String sha256;` with getters and setters. Leave the existing constructors as they are.
  - `final class DocumentLocation { static String of(Document document) throws BadRequestException }`
  - `FileStore` (no constructor arguments): `void writeFile(DocumentStore store, MultipartFile file, Document document) throws Exception`, `InputStream readFile(DocumentStore store, Document document) throws Exception`, `void deleteFile(DocumentStore store, Document document) throws Exception`, `boolean exists(DocumentStore store, Document document) throws Exception`. `DocumentStore` here is the model class.
  - A missing file makes `readFile` throw `java.nio.file.NoSuchFileException`.

- [ ] **Step 1: Write `DocumentLocationTest`**

`document(ns, path, name, contentId)` is a helper in the test that builds a `Document`.

```java
@Test void aDocumentWithAnIdHasItsOwnKey() throws Exception {
    var id = "0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11";
    assertEquals("docs/a/b/x.md." + id, DocumentLocation.of(document("docs", "a/b/", "x.md", id)));
}
@Test void aDocumentWithoutAnIdKeepsItsOldLocation() throws Exception {
    assertEquals("docs/a/b/x.md", DocumentLocation.of(document("docs", "a/b/", "x.md", null)));
    assertEquals("default/x.md", DocumentLocation.of(document(null, null, "x.md", null)));
}
@ParameterizedTest
@ValueSource(strings = {"../", "a/../../", "/etc/"})
void aPathCannotLeaveTheNamespace(String path) {
    assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", path, "x.md", null)));
}
@Test void aNameOrIdCannotChangeTheFolder() {
    assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", "..", null)));
    assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", "x.md", "../../y")));
}
```

- [ ] **Step 2: Write `FileStoreTest`**

Use `@TempDir Path dir`, a model `DocumentStore` whose folder is `dir`, and `MockMultipartFile`.

```java
@Test void writesThenReadsThenDeletes() throws Exception {
    var d = document("docs", "a/", "x.md", ID_1);
    assertFalse(files.exists(store, d));
    files.writeFile(store, file("one"), d);
    assertTrue(files.exists(store, d));
    assertEquals("one", text(files.readFile(store, d)));
    files.deleteFile(store, d);
    assertFalse(files.exists(store, d));
    files.deleteFile(store, d);                       // deleting again is harmless
}
@Test void twoUploadsOfOneNameDoNotTouchEachOther() throws Exception {
    files.writeFile(store, file("one"), document("docs", "", "x.md", ID_1));
    files.writeFile(store, file("two"), document("docs", "", "x.md", ID_2));
    assertEquals("one", text(files.readFile(store, document("docs", "", "x.md", ID_1))));
}
@Test void aMissingFileIsReported() {
    assertThrows(NoSuchFileException.class, () -> files.readFile(store, document("docs", "", "gone.md", ID_1)));
}
@Test void aFailedWriteThrowsAndLeavesNothing() throws Exception {
    var d = document("docs", "", "x.md", ID_1);
    // brokenFile(): a MultipartFile whose stream gives 3 bytes, then throws IOException("disk full")
    assertThrows(IOException.class, () -> files.writeFile(store, brokenFile(), d));
    assertFalse(files.exists(store, d));
}
```

- [ ] **Step 3: Run both classes.** Expected: they don't compile, because `DocumentLocation` is missing.

- [ ] **Step 4: Implement**

- `DocumentLocation.of` returns `<Namespace.normalise(namespace)>/<path><name>`, plus `.<contentId>` when there is one. A null path is empty. Throw `BadRequestException` when the path is absolute, when any segment of the path or the name is `..`, when the name contains `/`, or when `contentId` isn't a UUID.
- `FileStore` resolves that location under `store.getFolder()` and drops both Camel templates. `writeFile` creates the folders, opens the file with `CREATE_NEW`, copies the stream and calls `FileChannel.force(true)` before closing. On any exception it deletes the partial file and rethrows.
- `DocumentStore.put` builds the `Document` first, then calls `fileStore.writeFile(store, file, document)`. It doesn't set an ID yet, so for this task the writer replaces an existing file when `contentId` is null and uses `CREATE_NEW` otherwise.

- [ ] **Step 5: Run `DocumentLocationTest`, `FileStoreTest` and `DocumentTests`.** Expected: PASS.

- [ ] **Step 6: Commit** `fix(iac): write stored documents directly, and report failures`

---

### Task 2: IDs, hashes and the MinIO store

**Files:**
- Modify: `service/document/DocumentStore.java`, `service/document/MinioStore.java`
- Test: `api-iac/src/test/java/org/chthonios/iac/service/document/MinioStoreTest.java`, `DocumentStoreTest.java`

**Interfaces:**
- Consumes: `DocumentLocation.of`, and `FileStore` from Task 1.
- Produces:
  - `MinioStore`: `putDocument(DocumentStore store, MultipartFile file, Document document)`, `getDocument(store, document)`, `removeDocument(store, document)`, `boolean exists(store, document)`.
  - `DocumentStore` (service): `put` keeps its signature. New: `boolean exists(Document document) throws Exception` and `boolean isExternal(Document document)`, which is true for `file` and `minio` stores.

- [ ] **Step 1: Write `MinioStoreTest`**

Spy on `MinioStore` so that `getMinioClient` returns a mock `MinioClient`.

```java
@Test void everyOperationUsesTheDocumentsOwnKey() throws Exception {
    var key = "docs/x.md." + ID_1;
    minio.putDocument(store, file("one"), d);
    minio.getDocument(store, d);
    minio.removeDocument(store, d);
    verify(client).putObject(argThat(a -> a.object().equals(key)));
    verify(client).getObject(argThat(a -> a.object().equals(key)));
    verify(client).removeObject(argThat(a -> a.object().equals(key)));
}
@Test void aMissingObjectIsReportedLikeAMissingFile() throws Exception {
    // noSuchKey(): an ErrorResponseException whose errorResponse().code() is "NoSuchKey"
    when(client.getObject(any())).thenThrow(noSuchKey());
    when(client.statObject(any())).thenThrow(noSuchKey());
    assertThrows(NoSuchFileException.class, () -> minio.getDocument(store, d));
    assertFalse(minio.exists(store, d));
}
```

- [ ] **Step 2: Write `DocumentStoreTest`**

Use a real `FileStore` on a `@TempDir` and two stores: `file`, whose pattern is `stored`, and `default`, of type `crdb`.

```java
@Test void aStoredDocumentRecordsItsIdAndHash() throws Exception {
    var a = documents.put(file("x.md", "one"), "stored", "text/markdown", null);
    var b = documents.put(file("x.md", "one"), "stored", "text/markdown", null);
    assertEquals("7692c3ad3540bb803c020b3aee66cd8887123234ea0c6e7143c0add73ff431ed", a.getSpec().getSha256());
    assertNotEquals(a.getSpec().getContentId(), b.getSpec().getContentId());
    assertTrue(documents.exists(a) && documents.exists(b));
    assertTrue(documents.isExternal(a));
}
@Test void anInlineDocumentGainsOnlyTheHash() throws Exception {
    var d = documents.put(file("x.md", "one"), "elsewhere", "text/markdown", "UTF-8");
    assertNull(d.getSpec().getContentId());
    assertEquals("one", d.getSpec().getData());
    assertNotNull(d.getSpec().getSha256());
    assertFalse(documents.isExternal(d));
}
```

- [ ] **Step 3: Run both.** Expected: FAIL.

- [ ] **Step 4: Implement**

`put` gives external documents a random UUID. It computes the SHA-256 as lower-case hex while the bytes are written, by wrapping the stream in a `DigestInputStream`. `MinioStore` uses `DocumentLocation.of` for every key and turns a `NoSuchKey` error into `NoSuchFileException`. `exists` uses `statObject`.

- [ ] **Step 5: Run `MinioStoreTest`, `DocumentStoreTest`, `FileStoreTest` and `DocumentTests`.** Expected: PASS.

- [ ] **Step 6: Commit** `feat(iac): store each document upload under its own key, with a hash`

---

### Task 3: The order of an upload

**Files:**
- Create: `service/document/DocumentWriter.java`
- Modify: `api/DocumentsApi.java` (`create`), `api-iac/src/test/resources/config/application-in-memory.properties`
- Test: `api-iac/src/test/java/org/chthonios/iac/service/document/DocumentWriterTest.java`, `core/DocumentTests.java`

**Interfaces:**
- Consumes: `DocumentStore.put`, `delete`, `exists`, `isExternal`, and `ResourceRepository.queryResource(apiVersion, kind, namespace, name)`, which checks no permissions.
- Produces:

```java
@Component
public class DocumentWriter {
    @FunctionalInterface public interface Save { Object apply(Document document) throws Exception; }
    public DocumentWriter(DocumentStore documentStore, ResourceRepository resourceRepository)
    public Object write(MultipartFile file, String namespace, String contentType, String encoding, Save save) throws Exception
}
```

- [ ] **Step 1: Write `DocumentWriterTest`**

Use a real `DocumentStore` and `FileStore` on a `@TempDir`, and a mock `ResourceRepository`. `current` is the document the mock returns. `accept` is a `Save` that sets `current`.

```java
@Test void aReplacementRemovesTheOldBytes() throws Exception {
    writer.write(file("one"), "stored", TEXT, null, accept);
    var old = current;
    writer.write(file("two"), "stored", TEXT, null, accept);
    assertEquals("two", text(documents.get(current)));
    assertFalse(documents.exists(old));
}
@Test void aRefusedUploadChangesNothing() throws Exception {
    writer.write(file("one"), "stored", TEXT, null, accept);
    assertThrows(UnauthorisedAccessException.class, () -> writer.write(file("two"), "stored", TEXT, null,
            d -> { throw new UnauthorisedAccessException("no"); }));
    assertEquals("one", text(documents.get(current)));
    assertEquals(1, storedFiles());                   // regular files under the temp folder
}
@Test void bytesTheSavedResourcePointsToAreKept() throws Exception {
    assertThrows(IllegalStateException.class, () -> writer.write(file("one"), "stored", TEXT, null,
            d -> { current = d; throw new IllegalStateException("event not published"); }));
    assertEquals("one", text(documents.get(current)));
}
@Test void aDocumentFromBeforeThisChangeCanBeReplaced() throws Exception {
    current = legacyDocument("one");                  // no contentId, file at stored/x.md
    var legacy = current;
    writer.write(file("two"), "stored", TEXT, null, accept);
    assertEquals("two", text(documents.get(current)));
    assertFalse(documents.exists(legacy));
}
@Test void failingToRemoveOldBytesIsNotAFailedUpload() throws Exception {
    writer.write(file("one"), "stored", TEXT, null, accept);
    doThrow(new IOException("busy")).when(documents).delete(any());   // documents is a Mockito spy
    writer.write(file("two"), "stored", TEXT, null, accept);
    assertEquals("two", text(documents.get(current)));
}
```

- [ ] **Step 2: Add two tests to `DocumentTests`**

Add a third store to the test properties: `guarded`, type `file`, pattern `guarded-store`, folder `./build/guarded-store`.

- `refusedUploadLeavesTheDocument`: upload `keep.txt` with the content `one` to `guarded-store`. Then apply a `Role` (verbs `create` and `update` on `Document`) and a `RoleBinding` to `User` `someone-else`, both in that namespace. Upload `keep.txt` again with the content `two` and expect a 4xx status. Download it and expect `one`. Remove the binding and the role in a `finally` block, because the test context is shared.
- `replacedDocumentDownloadsTheNewContent`: upload `one` and then `two` as `replace.txt` to `test-store`, and expect `two`.

- [ ] **Step 3: See the bug, then the missing class.** First run `DocumentTests` with only Step 2's tests added. Expected: `refusedUploadLeavesTheDocument` fails or errors. Uploads now have their own keys, so if it already passes, check that the file for the first upload also remains under `./build/guarded-store`, and go on. Then add `DocumentWriterTest`. Expected: it doesn't compile.

- [ ] **Step 4: Implement `write`**

```
previous = the stored Document, or null on ResourceNotFoundException
document = documentStore.put(...)
try   result = save.apply(document)
catch e:
    stored = the stored Document, or null
    if stored's contentId differs from document's: delete document's bytes, adding any failure to e as suppressed
    rethrow e
if previous is external and its contentId differs from document's:
    delete previous's bytes; on failure log a warning with the namespace, name and contentId
return result
```

If the check after a failure can't read the repository, keep the bytes: an unused file is harmless, and a missing one isn't. For inline documents, skip both deletions. In `DocumentsApi.create`, replace the `put` and the `try` block with one call to `documentWriter.write`, passing `insertOrUpdateResources` as the `Save`.

- [ ] **Step 5: Run both classes, and `RbacTests`.** Expected: PASS.

- [ ] **Step 6: Commit** `fix(iac): a refused upload no longer destroys the stored document`

---

### Task 4: Re-applying a document's YAML

`POST /resources` can update a stored `Document` without uploading anything. Until now its location came from its name, so this was safe. With an ID in the spec, older YAML would lose track of the bytes.

**Files:**
- Create: `service/controller/DocumentContentController.java`
- Modify: `service/ResourceControllerFactory.java` (`documentController`)
- Test: `core/DocumentTests.java`

**Interfaces:**
- Consumes: `DocumentStore.exists` and `isExternal`, and `ResourceRepository.queryResource`.
- Produces: `class DocumentContentController extends DelegatingController`, with the constructor `(ResourceController delegate, DocumentStore documentStore, ResourceRepository resourceRepository)`. It goes between `ResourceSchemaValidationController` and `StoreAndForwardController`, so it runs after authorisation and before the resource is saved.

- [ ] **Step 1: Add the tests to `DocumentTests`**

- `reappliedYamlKeepsTheStoredContent`: upload `one` as `again.txt` to `test-store`. Apply a `Document` of that name with a label and a spec holding only `contentType: text/plain`. Expect the download to return `one`, and the resource to have the label.
- `yamlFromBeforeAReplacementKeepsTheCurrentContent`: upload `one`, GET the resource as JSON, upload `two`, then apply the saved JSON. Expect `two`.

- [ ] **Step 2: Run them.** Expected: FAIL on the download.

- [ ] **Step 3: Implement `beforeUpdate`**

When the stored document is external and the incoming one's bytes don't exist (`exists` is false, or its spec is null), copy `store`, `path`, `contentId`, `sha256` and `size` from the stored spec to the incoming one. Otherwise change nothing. A new upload passes through, because its bytes are already written.

- [ ] **Step 4: Run `DocumentTests` and `DocumentWriterTest`.** Expected: PASS.

- [ ] **Step 5: Commit** `fix(iac): re-applying a document's YAML keeps its content`

---

### Task 5: Reading during a replacement, and notes

**Files:**
- Modify: `api/DocumentsApi.java` (`getDocument`), `CHANGELOG.md`, `docs/iac/resource-reference.md` (the `Document` table)
- Test: `api-iac/src/test/java/org/chthonios/iac/api/DocumentsApiReadTest.java`, `core/DocumentTests.java`

**Interfaces:**
- Consumes: `NoSuchFileException` from both stores.

- [ ] **Step 1: Write the tests**

- `DocumentsApiReadTest.readsAgainWhenTheBytesWereJustReplaced`: a mock `DocumentStore` throws `NoSuchFileException` for the first resource and returns `two` for the second. Expect `two`, and the resource to have been read twice.
- `DocumentTests.missingBytesAreNotFound`: upload to `test-store`, delete every file for that name under `./build/test-store`, and expect 404 from the download.

- [ ] **Step 2: Run them.** Expected: FAIL.

- [ ] **Step 3: Implement.** On `NoSuchFileException`, `getDocument` reads the resource again and tries once more. A second failure becomes `ResourceNotFoundException`.

- [ ] **Step 4: Document it.** Add `spec.contentId` ("Identifies the stored bytes. Set by the server") and `spec.sha256` ("SHA-256 of the content, in hex. Set by the server on upload") to the resource reference. Under `[Unreleased]` in the changelog, add a `Fixed` entry: a refused or failed upload to a file or MinIO store no longer destroys or hides the existing document. Say that a server older than this change can't read documents written by a newer one, so all nodes of a cluster must be upgraded before uploading.

- [ ] **Step 5: Run the whole module:** `mvn -q test -pl api-iac -am`. Expected: BUILD SUCCESS.

- [ ] **Step 6: Commit** `fix(iac): retry a document read once when its content was just replaced`

---

## Not in this plan

- Clearing up files left by a crash between writing the bytes and saving the resource.
- Moving or renaming a stored document. Its location comes from its name, so a move already loses its bytes today. That needs its own fix.
