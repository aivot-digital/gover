package de.aivot.prosuna.backend.javascript.providers;

import de.aivot.prosuna.backend.plugins.core.v1.javascript.HttpJavascriptV1;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.AuthoredTargetHttpService;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpResponse;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HttpJavascriptPluginTest {

    private AuthoredTargetHttpService httpService;

    @BeforeEach
    void setUp() {
        httpService = mock(AuthoredTargetHttpService.class);
    }

    @Test
    void get() {
        try (var jsService = new JavascriptEngine(new HttpJavascriptV1(httpService))) {
            HttpResponse<String> mockResponse = mock(HttpResponse.class);
            when(mockResponse.statusCode())
                    .thenReturn(200);
            when(mockResponse.body())
                    .thenReturn("{}");
            when(httpService.get(any(URI.class)))
                    .thenReturn(mockResponse);
            when(httpService.get(any(URI.class), any(HttpServiceHeaders.class)))
                    .thenReturn(mockResponse);

            var result = jsService.evaluateCode(new JavascriptCode().setCode("_http_v1.get('https://postman-echo.com/get?test=value', {'x-test-header': 'header-value'}).body;"));

            assertEquals("{}", result.asString());
        } catch (Exception e) {
            fail(e);
        }
    }

    @ParameterizedTest
    @CsvSource({
            // Loopback is blocked by default; allowed, the connection fails because nothing listens on the port.
            "''",
            "127.0.0.1",
    })
    void getAndPost_ShouldReturnAStatusForBlockedTargetsAndFailedConnections(String allowedAddress) throws Exception {
        var properties = new HttpServiceProperties();
        properties.setConnectionTimeoutSeconds(2);
        properties.setReadTimeoutSeconds(2);
        properties.setAllowedAddresses(List.of(allowedAddress));

        try (var jsService = new JavascriptEngine(new HttpJavascriptV1(new AuthoredTargetHttpService(properties)))) {
            var url = "http://127.0.0.1:%d/intern".formatted(unusedPort());

            assertEquals("500", jsService.evaluateCode(new JavascriptCode().setCode("String(_http_v1.get('%s', {}).statusCode)".formatted(url))).asString());
            assertEquals("500", jsService.evaluateCode(new JavascriptCode().setCode("String(_http_v1.post('%s', '{}', {}).statusCode)".formatted(url))).asString());
        }
    }

    private static int unusedPort() throws IOException {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @Test
    void post() {
        try (var jsService = new JavascriptEngine(new HttpJavascriptV1(httpService))) {
            HttpResponse<String> mockResponse = mock(HttpResponse.class);
            when(mockResponse.statusCode())
                    .thenReturn(200);
            when(mockResponse.body())
                    .thenReturn("{}");
            when(httpService.post(any(URI.class), any()))
                    .thenReturn(mockResponse);
            when(httpService.post(any(URI.class), any(), any(HttpServiceHeaders.class)))
                    .thenReturn(mockResponse);

            var result = jsService.evaluateCode(new JavascriptCode().setCode("_http_v1.post('https://postman-echo.com/post?test=value', JSON.stringify({'test-field': 'field-value'}), {'x-test-header': 'header-value'}).body;"));

            assertEquals("{}", result.asString());
        } catch (Exception e) {
            fail(e);
        }
    }
}