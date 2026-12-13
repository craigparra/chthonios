package org.chthonios.iac.service.document;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link DocumentLocation}.
 */
class DocumentLocationTest {

    static Document document(String namespace, String path, String name, String contentId) {
        var spec = new DocumentSpec();
        spec.setPath(path);
        spec.setContentId(contentId);
        return new Document(new ResourceMetadata(name, namespace), spec);
    }

    @Test
    void aDocumentWithAnIdHasItsOwnKey() throws Exception {
        var id = "0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11";
        assertEquals("docs/a/b/x.md.content-" + id, DocumentLocation.of(document("docs", "a/b/", "x.md", id)));
    }

    @Test
    void aDocumentWithoutAnIdKeepsItsOldLocation() throws Exception {
        assertEquals("docs/a/b/x.md", DocumentLocation.of(document("docs", "a/b/", "x.md", null)));
        assertEquals("default/x.md", DocumentLocation.of(document(null, null, "x.md", null)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../", "..", "a/..", "/etc", "a/../../", "/etc/", "./", "a/./b/"})
    void aPathCannotLeaveTheNamespace(String path) {
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", path, "x.md", null)));
    }

    @ParameterizedTest
    @CsvSource({"a+b.txt,a b.txt", "a%2Bb.txt,a b.txt", "a%20b.txt,A B.TXT", "%C3%A9.txt,e\u0301.txt", "x.md,x.md"})
    void aNameMayBeDecodedToAnother(String name, String fileName) {
        assertTrue(DocumentLocation.mayBeDecodedTo(name, fileName));
        assertFalse(DocumentLocation.mayBeDecodedTo(name, "z" + fileName));
    }

    @Test
    void aNameOrIdCannotChangeTheFolder() {
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", "..", null)));
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", ".", null)));
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", "x.md", "../../y")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "a/"})
    void aPathIsAFolderWithOrWithoutASeparator(String path) throws Exception {
        // So b.txt with the path "a" never has the key of ab.txt.
        var id = "0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11";
        assertEquals("docs/a/b.txt", DocumentLocation.of(document("docs", path, "b.txt", null)));
        assertEquals("docs/a/b.txt.content-" + id, DocumentLocation.of(document("docs", path, "b.txt", id)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"x.md.content-0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11", "X.MD.CONTENT-0B8F2A52-3F0E-4A52-9D55-5A1C1F1F0C11"})
    void aNameThatLooksLikeAnUploadsKeyNeedsAnIdOfItsOwn(String name) throws Exception {
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", name, null)));
        var id = "6f0e1f6c-7a0b-4b52-9c4e-0d6f3f6f8a11";
        assertEquals("docs/" + name + ".content-" + id, DocumentLocation.of(document("docs", "", name, id)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"backup.0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11", "0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11",
            "x.content-0b8f2a52-3f0e-4a52-9d55-5a1c1f1f0c11.md", "x.content-1-2-3-4-5", "x.content-"})
    void anyOtherNameKeepsItsOldLocation(String name) throws Exception {
        assertEquals("docs/" + name, DocumentLocation.of(document("docs", "", name, null)));
    }
}
