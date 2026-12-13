package org.chthonios.iac.service.document;

import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentStore;
import org.chthonios.core.lang.BadRequestException;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.EnumSet;

/**
 * Local filesystem-backed document store implementation.
 *
 * <p>Writes, reads and deletes documents directly with {@code java.nio.file}, under the configured
 * folder, at the location given by {@link DocumentLocation}. A write that fails throws and leaves no
 * partial file behind.</p>
 *
 * <p>The content of a document from before content IDs may be where Camel wrote it, under a decoded name. It is
 * read there when its own location holds nothing, and never deleted there.</p>
 *
 * @since 1.0.0
 */
@Component
public class FileStore {

    /** The longest file name, in bytes, that common file systems accept. */
    private static final int MAX_FILE_NAME = 255;

    /**
     * Writes an uploaded file to the location of the given document.
     *
     * <p>The content is written to a new file, and the write fails if that file already exists, so a
     * write never replaces an existing document. The content is forced to disk before the file is
     * closed, and a partial file is deleted if the write fails.</p>
     *
     * @param store    the document store configuration providing the target folder
     * @param file     the uploaded multipart file
     * @param document the document whose location is written
     * @throws BadRequestException if the document's name is too long for a file name that also holds its content ID
     * @throws Exception           if the write operation fails
     */
    public void writeFile (DocumentStore store, MultipartFile file, Document document) throws Exception {
        var target = resolve(store, document);
        var suffix = nameLength(target) - document.getMetadata().getName().getBytes(StandardCharsets.UTF_8).length;
        if (nameLength(target) > MAX_FILE_NAME) {
            throw new BadRequestException(String.format("Document name is too long for a file store: it can have up to %d bytes in UTF-8",
                    MAX_FILE_NAME - suffix));
        }
        Files.createDirectories(target.getParent());
        var channel = FileChannel.open(target, EnumSet.of(StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW));
        try {
            try (var in = file.getInputStream()) {
                in.transferTo(Channels.newOutputStream(channel));
            }
            force(channel);
            channel.close();
        } catch (Exception e) {
            discard(channel, target, e);
            throw e;
        }
    }

    /** Forces the written content to disk; a seam for tests. */
    void force(FileChannel channel) throws IOException {
        channel.force(true);
    }

    /**
     * Opens the content of a document on the local filesystem.
     *
     * @param store    the document store configuration providing the base folder
     * @param document the document whose location is read
     * @return an {@link InputStream} over the file content
     * @throws java.nio.file.NoSuchFileException if there is no such file
     * @throws Exception                         if the read operation fails
     */
    public InputStream readFile (DocumentStore store, Document document) throws Exception {
        return Files.newInputStream(locate(store, document));
    }

    /**
     * Deletes a document from the local filesystem. Deleting a file that is not there is harmless. A file that is
     * only found under a decoded name is kept, as another document may use it.
     *
     * @param store    the document store configuration providing the base folder
     * @param document the document whose location is deleted
     * @throws Exception if the delete operation fails
     */
    public void deleteFile (DocumentStore store, Document document) throws Exception {
        Files.deleteIfExists(resolve(store, document));
    }

    /**
     * Tells whether the content of a document is on the local filesystem.
     *
     * @param store    the document store configuration providing the base folder
     * @param document the document whose location is checked
     * @return {@code true} if the file exists
     * @throws Exception if the location is invalid
     */
    public boolean exists (DocumentStore store, Document document) throws Exception {
        return Files.exists(locate(store, document));
    }

    /**
     * Tells whether the location that Camel used for a document is the file that a delete of another document would
     * remove. It throws if that can't be checked.
     */
    boolean readsFileOf(DocumentStore store, Document document, DocumentStore ownersStore, Document owner) throws IOException, BadRequestException {
        var location = DocumentLocation.ofOldFile(document);
        if (location == null) {
            return false;
        }
        var old = resolve(DocumentLocation.decodeFolder(store.getFolder()), location);
        var owned = resolve(ownersStore, owner);
        return !isMissing(old) && !isMissing(owned) && Files.isSameFile(old, owned);
    }

    /** Returns the document's own location, or the one Camel used for it if only that one holds a file. */
    private Path locate(DocumentStore store, Document document) throws BadRequestException {
        var location = DocumentLocation.ofOldFile(document);
        var old = location == null ? null : resolve(DocumentLocation.decodeFolder(store.getFolder()), location);
        if (old == null || !Files.exists(old)) {
            return resolve(store, document);
        }
        try {
            var own = resolve(store, document);
            return isMissing(own) ? old : own;
        } catch (BadRequestException e) {
            // Camel accepted some paths that a document can't have now, such as one that starts with a separator.
            return old;
        }
    }

    /** Tells whether there is certainly no such file. A failed check is not a missing file. */
    private static boolean isMissing(Path file) {
        return Files.notExists(file) || (!Files.exists(file) && nameLength(file) > MAX_FILE_NAME);
    }

    private static int nameLength(Path file) {
        return file.getFileName().toString().getBytes(StandardCharsets.UTF_8).length;
    }

    private Path resolve(DocumentStore store, Document document) throws BadRequestException {
        return resolve(store.getFolder(), DocumentLocation.of(document));
    }

    private static Path resolve(String storeFolder, String location) throws BadRequestException {
        var folder = Path.of(storeFolder).toAbsolutePath().normalize();
        var target = folder.resolve(location).normalize();
        if (!target.startsWith(folder)) {
            throw new BadRequestException("Document location is outside the store: " + target);
        }
        return target;
    }

    private void discard(FileChannel channel, Path target, Exception cause) {
        try {
            channel.close();
        } catch (IOException e) {
            cause.addSuppressed(e);
        }
        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            cause.addSuppressed(e);
        }
    }
}
