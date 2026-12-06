package org.chthonios.core.bus.lang;

import org.chthonios.core.lang.MimeUtils;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.context.ActiveProfiles;

import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.assertEquals;

@ActiveProfiles(PROFILE_IN_MEMORY)
class MimeUtilsTest {

    @ParameterizedTest(name = "getMimeType({0}) = {1}")
    @CsvSource({
        // MS Office
        "document.doc,  application/msword",
        "document.docx, application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "sheet.xlsx,    application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "deck.pptx,     application/vnd.openxmlformats-officedocument.presentationml.presentation",
        // OpenOffice
        "text.odt,      application/vnd.oasis.opendocument.text",
        "calc.ods,      application/vnd.oasis.opendocument.spreadsheet",
        // Common document types
        "report.pdf,    application/pdf",
        "readme.txt,    text/plain",
        "letter.rtf,    application/rtf",
        // Image types — JVM file-name map resolves .jpg/.png before the custom map
        "photo.jpg,     image/jpeg",
        "logo.png,      image/png",
        // RDF and semantic web
        "index.ttl,     text/turtle",
        "data.nt,       application/n-triples",
        "data.nq,       application/n-quads",
        "data.trig,     application/trig",
        "rules.n3,      text/n3",
        "context.jsonld, application/ld+json",
        "schema.rdf,    application/rdf+xml",
        "ontology.owl,  application/rdf+xml",
        // Data
        "resources.yaml, application/yaml",
        "resources.yml, application/yaml",
        // Unknown extension falls back to octet-stream
        "file.xyz123,   application/octet-stream",
    })
    void getMimeType_returnsExpectedMimeType(String fileName, String expectedMimeType) {
        assertEquals(expectedMimeType.trim(), MimeUtils.getMimeType(fileName));
    }

    @ParameterizedTest(name = "getMimeType JVM-known: {0}")
    @CsvSource({
        "index.html, text/html",
        "style.css,  text/css",
    })
    void getMimeType_jvmKnownTypes_returnsCorrectType(String fileName, String expectedMimeType) {
        // JVM file name map knows these; result may vary by JRE but should be non-null and non-octet-stream
        String actual = MimeUtils.getMimeType(fileName);
        assertEquals(expectedMimeType.trim(), actual,
            "JVM should know MIME for " + fileName);
    }
}
