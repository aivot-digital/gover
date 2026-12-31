package de.aivot.prosuna.backend.storage.services;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.DefaultResourceLoader;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KnownExtensionsServiceTest {
    @ParameterizedTest
    @CsvSource({
            "brief.doc, application/msword",
            "brief.docx, application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "tabelle.xls, application/vnd.ms-excel",
            "Tabelle.XLSX, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "folien.ppt, application/vnd.ms-powerpoint",
            "folien.pptx, application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "karte.geojson, application/json",
            "brief.odt, application/vnd.oasis.opendocument.text",
            "brief.fodt, application/vnd.oasis.opendocument.text-flat-xml",
            "tabelle.fods, application/vnd.oasis.opendocument.spreadsheet-flat-xml",
            "folien.fodp, application/vnd.oasis.opendocument.presentation-flat-xml",
            "skizze.fodg, application/vnd.oasis.opendocument.graphics-flat-xml"
    })
    void shouldTellSimilarEndingsApart(String filename, String expectedMimeType) {
        var service = new KnownExtensionsService(new DefaultResourceLoader());
        service.init();

        assertEquals(Optional.of(expectedMimeType), service.determineMimeType(filename));
    }
}
