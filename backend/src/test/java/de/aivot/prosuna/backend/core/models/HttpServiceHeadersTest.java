package de.aivot.prosuna.backend.core.models;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpServiceHeadersTest {
    @Test
    void with_ShouldReplaceHeaderNamesCaseInsensitively() {
        var headers = HttpServiceHeaders
                .create()
                .with("content-type", "text/plain")
                .withContentType(HttpServiceHeaders.APPLICATION_JSON);

        var values = new LinkedHashMap<String, String>();
        headers.forEach(values::put);

        assertEquals(Map.of("content-type", HttpServiceHeaders.APPLICATION_JSON), values);
    }
}
