package org.chthonios.iac.service.document;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.model.core.DocumentSpec;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
        assertEquals("docs/a/b/x.md." + id, DocumentLocation.of(document("docs", "a/b/", "x.md", id)));
    }

    @Test
    void aDocumentWithoutAnIdKeepsItsOldLocation() throws Exception {
        assertEquals("docs/a/b/x.md", DocumentLocation.of(document("docs", "a/b/", "x.md", null)));
        assertEquals("default/x.md", DocumentLocation.of(document(null, null, "x.md", null)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../", "a/../../", "/etc/", "./", "a/./b/"})
    void aPathCannotLeaveTheNamespace(String path) {
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", path, "x.md", null)));
    }

    @Test
    void aNameOrIdCannotChangeTheFolder() {
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", "..", null)));
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", ".", null)));
        assertThrows(BadRequestException.class, () -> DocumentLocation.of(document("docs", "", "x.md", "../../y")));
    }
}
