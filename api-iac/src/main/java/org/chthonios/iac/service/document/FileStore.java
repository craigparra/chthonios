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
 * @since 1.0.0
 */
@Component
public class FileStore {

    /**
     * Writes an uploaded file to the location of the given document.
     *
     * <p>A document with a content ID is written to a new file, and the write fails if that file
     * already exists. A document without one replaces any file at its old location. The content is
     * forced to disk before the file is closed, and a partial file is deleted if the write fails.</p>
     *
     * @param store    the document store configuration providing the target folder
     * @param file     the uploaded multipart file
     * @param document the document whose location is written
     * @throws Exception if the write operation fails
     */
    public void writeFile (DocumentStore store, MultipartFile file, Document document) throws Exception {
        var target = resolve(store, document);
        Files.createDirectories(target.getParent());
        var options = EnumSet.of(StandardOpenOption.WRITE);
        if (document.getSpec() != null && document.getSpec().getContentId() != null) {
            options.add(StandardOpenOption.CREATE_NEW);
        } else {
            options.add(StandardOpenOption.CREATE);
            options.add(StandardOpenOption.TRUNCATE_EXISTING);
        }
        var channel = FileChannel.open(target, options);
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
        return Files.newInputStream(resolve(store, document));
    }

    /**
     * Deletes a document from the local filesystem. Deleting a file that is not there is harmless.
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
        return Files.exists(resolve(store, document));
    }

    private Path resolve(DocumentStore store, Document document) throws BadRequestException {
        var folder = Path.of(store.getFolder()).toAbsolutePath().normalize();
        var target = folder.resolve(DocumentLocation.of(document)).normalize();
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
