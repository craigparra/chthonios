package org.chthonios.iac.service.document;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.ResourceMetadata;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out where a {@link Document}'s content is kept in a file or MinIO store.
 *
 * <p>A document with a content ID is kept under a key of its own,
 * {@code <namespace>/<path><name>.content-<contentId>}, so that an upload that is refused cannot damage
 * an existing document. A document without one is kept at its old location,
 * {@code <namespace>/<path><name>}. The path is a folder, with or without a {@code /} at its end.</p>
 *
 * <p>Within a namespace a key belongs to one document name, so that no document can read or delete the
 * content of another.</p>
 *
 * <p>The stores before content IDs didn't always use the path and name as they were given.
 * {@link #ofOldFile} and {@link #ofOldObject} give the locations they used. Content is read there, and never
 * written or deleted, because two names could share one location.</p>
 *
 * @since 1.0.0
 */
final class DocumentLocation {

    /** Comes between the name and the content ID. */
    private static final String ID_SUFFIX = ".content-";

    /** A name that looks like the key of a document with a content ID. Some stores ignore case. */
    private static final Pattern NAME_WITH_ID = Pattern.compile(
            ".*" + Pattern.quote(ID_SUFFIX) + "\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    /** The escaped bytes of one or more characters, such as {@code %20} or {@code %C3%A9}. */
    private static final Pattern ESCAPED = Pattern.compile("(?:%\\p{XDigit}{2})+");

    private DocumentLocation() {
    }

    /**
     * Returns the key under which the content of the given document is kept.
     *
     * @param document the document whose location is wanted
     * @return the key, relative to the store's folder or bucket
     * @throws BadRequestException if the path is absolute, a segment of the namespace, path or name is {@code ..} or
     *                             {@code .}, the name contains {@code /}, the content ID is not a UUID, or there is none
     *                             and the name ends in {@code .content-} and a UUID
     */
    static String of(Document document) throws BadRequestException {
        var namespace = Namespace.normalise(document.getMetadata().getNamespace());
        var spec = document.getSpec();
        var path = spec == null || spec.getPath() == null ? "" : spec.getPath();
        var name = document.getMetadata().getName();
        if (path.startsWith("/") || namespace.startsWith("/")) {
            throw new BadRequestException("Document path must be relative: " + path);
        }
        if (!path.isEmpty() && !path.endsWith("/")) {
            path += "/";
        }
        if (name == null || name.isEmpty() || name.contains("/") || name.equals("..") || name.equals(".")) {
            throw new BadRequestException("Invalid document name: " + name);
        }
        for (var segment : (namespace + "/" + path).split("/")) {
            if (segment.equals("..") || segment.equals(".")) {
                throw new BadRequestException("Document path cannot leave its namespace: " + path);
            }
        }
        var location = namespace + "/" + path + name;
        var contentId = spec == null ? null : spec.getContentId();
        if (contentId == null) {
            if (NAME_WITH_ID.matcher(name).matches()) {
                throw new BadRequestException("Document name is reserved for the content of another document: " + name);
            }
            return location;
        }
        try {
            return location + ID_SUFFIX + UUID.fromString(contentId);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid content ID: " + contentId);
        }
    }

    /**
     * Returns where a file store wrote the content of the given document before content IDs. It used a Camel file URI,
     * so the path and name were decoded, and {@code .} and empty segments of the path were dropped.
     *
     * @param document the document whose location is wanted
     * @return the location, relative to the store's decoded folder (see {@link #decodeFolder}), or {@code null} if the
     *         document has a content ID, or a file store couldn't have read it there, or its location belongs to
     *         another document or namespace
     */
    static String ofOldFile(Document document) {
        var namespace = Namespace.normalise(document.getMetadata().getNamespace());
        var name = document.getMetadata().getName();
        // A decoded namespace is the folder of another one.
        if (name == null || !decodeFolder(namespace).equals(namespace)) {
            return null;
        }
        name = decodeName(name);
        var path = decodeFolder(pathOf(document));
        // Camel took a backslash for a separator. It wrote a name with a separator to a folder, but couldn't read it.
        return name.contains("\\") || (path + name).contains("\0") ? null : old(document, path, name);
    }

    /**
     * Returns the key under which a MinIO store kept the content of the given document before content IDs. The client
     * dropped a {@code /} at the start of the path, and changed nothing else.
     *
     * @param document the document whose key is wanted
     * @return the key, or {@code null} if the document has a content ID or its key is invalid
     */
    static String ofOldObject(Document document) {
        return old(document, pathOf(document), document.getMetadata().getName());
    }

    /**
     * Decodes a folder the way a Camel file URI did: twice, keeping plus signs, and ending at a question mark.
     *
     * @param folder the folder as given
     * @return the folder that was used
     */
    static String decodeFolder(String folder) {
        var decoded = decode(decode(folder));
        var end = decoded.indexOf('?');
        return (end < 0 ? decoded : decoded.substring(0, end)).replace('\\', '/');
    }

    /**
     * Tells whether a file store before content IDs may have used a file name for a document with the given name.
     * Case and the form of accented letters are ignored, as they are by some file systems.
     *
     * @param name     the name of the document
     * @param fileName the name of the file
     * @return {@code false} if the document can't have used such a file, whatever its path
     */
    static boolean mayBeDecodedTo(String name, String fileName) {
        return fold(decodeName(name)).equals(fold(fileName));
    }

    private static String fold(String name) {
        var folded = Normalizer.normalize(name, Normalizer.Form.NFD).toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT);
        return Normalizer.normalize(folded, Normalizer.Form.NFD);
    }

    /** Decodes a name the way a Camel file URI did: once, also turning an escaped plus sign into a space. */
    private static String decodeName(String name) {
        return decode(name).replace('+', ' ');
    }

    /** Checks an old location in the same way as a current one, without the separators and dots that were dropped. */
    private static String old(Document document, String path, String name) {
        if (document.getSpec() != null && document.getSpec().getContentId() != null) {
            return null;
        }
        var spec = new DocumentSpec();
        spec.setPath((path + "/").replaceAll("(?<=^|/)(?:\\.?/)+", ""));
        try {
            return of(new Document(new ResourceMetadata(name, document.getMetadata().getNamespace()), spec));
        } catch (BadRequestException e) {
            return null;
        }
    }

    private static String pathOf(Document document) {
        var path = document.getSpec() == null ? null : document.getSpec().getPath();
        return path == null ? "" : path;
    }

    /** Decodes escaped bytes once. A percent sign that starts no escaped byte stays as it is. */
    private static String decode(String text) {
        return ESCAPED.matcher(text).replaceAll(escaped -> Matcher.quoteReplacement(new String(
                HexFormat.of().parseHex(escaped.group().replace("%", "")), StandardCharsets.UTF_8)));
    }
}
