package org.chthonios.iac.service.document;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.Namespace;

import java.util.UUID;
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
 * @since 1.0.0
 */
final class DocumentLocation {

    /** Comes between the name and the content ID. */
    private static final String ID_SUFFIX = ".content-";

    /** A name that looks like the key of a document with a content ID. Some stores ignore case. */
    private static final Pattern NAME_WITH_ID = Pattern.compile(
            ".*" + Pattern.quote(ID_SUFFIX) + "\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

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
}
