package de.aivot.prosuna.backend.javascript.providers;

import de.aivot.prosuna.backend.plugins.core.v1.javascript.HttpJavascriptV1;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.AuthoredTargetHttpService;
import de.aivot.prosuna.backend.javascript.exceptions.JavascriptException;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpResponse;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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

    /** A POST request can change data in another system, so an element without a transaction must not repeat it. */
    @Test
    void rejectsOnlyPostRequestsWhileAnElementRunsOutsideATransaction() throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.body()).thenReturn("{}");
        when(httpService.get(any(URI.class), any(HttpServiceHeaders.class))).thenReturn(response);

        try (var jsService = new JavascriptEngine(new HttpJavascriptV1(httpService)); var ignored = ScriptChangeGuard.readOnly()) {
            assertEquals("{}", jsService.evaluateCode(new JavascriptCode().setCode("_http_v1.get('https://example.org', {}).body;")).asString());
            var error = assertThrows(JavascriptException.class,
                    () -> jsService.evaluateCode(new JavascriptCode().setCode("_http_v1.post('https://example.org', '', {}).body;")));
            assertTrue(ScriptChangeRejectedException.isCauseOf(error));
        }
        verify(httpService, never()).post(any(URI.class), any(), any(HttpServiceHeaders.class));
    }

    @ParameterizedTest
    @CsvSource({
            // Loopback is blocked by default; allowed, the connection fails because nothing listens on the port.
            "'', Die Adresse „127.0.0.1“ ist für HTTP-Aufrufe aus Prozessen gesperrt.",
            "127.0.0.1, Die HTTP-Schnittstelle konnte nicht erreicht werden.",
    })
    void getAndPost_ShouldReturnAStatusAndANeutralMessageForBlockedTargetsAndFailedConnections(String allowedAddress, String message) throws Exception {
        try (var jsService = new JavascriptEngine(new HttpJavascriptV1(httpServiceAllowing(allowedAddress)))) {
            var url = "http://user:private-password@127.0.0.1:%d/private-path?token=private-token".formatted(unusedPort());

            assertEquals("500 " + message, evaluate(jsService, "(r => r.statusCode + ' ' + r.body)(_http_v1.get('%s', {}))".formatted(url)));
            assertEquals("500 " + message, evaluate(jsService, "(r => r.statusCode + ' ' + r.body)(_http_v1.post('%s', '{}', {}))".formatted(url)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://user:private-password@prosuna.test/private path",
            // The JDK client accepts no underscore in a host name.
            "http://user:private-password@fach_system:9/private-path",
    })
    void getAndPost_ShouldNotQuoteAnInvalidUrl(String url) throws Exception {
        try (var jsService = new JavascriptEngine(new HttpJavascriptV1(httpServiceAllowing("127.0.0.1")))) {
            for (var call : List.of("get('%s', {})", "post('%s', '{}', {})")) {
                var exception = assertThrows(JavascriptException.class, () -> evaluate(jsService, "_http_v1." + call.formatted(url)));

                // The log also contains the messages of all causes.
                var stackTrace = new StringWriter();
                exception.printStackTrace(new PrintWriter(stackTrace));
                assertTrue(stackTrace.toString().contains("Die Zieladresse (URL) oder ein Header für den HTTP-Aufruf ist ungültig."), stackTrace.toString());
                assertFalse(stackTrace.toString().contains("private-"), stackTrace.toString());
            }
        }
    }

    private static String evaluate(JavascriptEngine jsService, String code) throws Exception {
        return jsService.evaluateCode(new JavascriptCode().setCode(code)).asString();
    }

    private static AuthoredTargetHttpService httpServiceAllowing(String allowedAddress) {
        var properties = new HttpServiceProperties();
        properties.setConnectionTimeoutSeconds(2);
        properties.setReadTimeoutSeconds(2);
        properties.setAllowedAddresses(List.of(allowedAddress));
        return new AuthoredTargetHttpService(properties);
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

    @Test
    void getAndPost_ShouldSendTheHeaderValuesOfTheScript() throws Exception {
        assertSentHeaders("{'Authorization': 'Bearer abc'}", "Authorization=Bearer abc;");
        assertSentHeaders("(token => ({'Authorization': `Bearer ${token}`}))('ä' + 'bc')", "Authorization=Bearer äbc;");
        assertSentHeaders("{'X-Empty': ''}", "X-Empty=;");
        assertSentHeaders("{'X-Number': 5}", "X-Number=5;");
        assertSentHeaders("{'X-Boolean': true}", "X-Boolean=true;");
        assertSentHeaders("{'X-Null': null, 'X-Undefined': undefined}", "");
    }

    private void assertSentHeaders(String headers, String expected) throws Exception {
        try (var jsService = new JavascriptEngine(new HttpJavascriptV1(httpService))) {
            HttpResponse<String> mockResponse = mock(HttpResponse.class);
            var sent = new StringBuilder();
            when(httpService.get(any(URI.class), any(HttpServiceHeaders.class))).thenAnswer(call -> {
                call.getArgument(1, HttpServiceHeaders.class).forEach((name, value) -> sent.append("%s=%s;".formatted(name, value)));
                return mockResponse;
            });
            when(httpService.post(any(URI.class), any(), any(HttpServiceHeaders.class))).thenAnswer(call -> {
                call.getArgument(2, HttpServiceHeaders.class).forEach((name, value) -> sent.append("%s=%s;".formatted(name, value)));
                return mockResponse;
            });

            jsService.evaluateCode(new JavascriptCode().setCode("_http_v1.get('https://prosuna.test', %s);".formatted(headers)));
            assertEquals(expected, sent.toString());

            sent.setLength(0);
            jsService.evaluateCode(new JavascriptCode().setCode("_http_v1.post('https://prosuna.test', '{}', %s);".formatted(headers)));
            assertEquals(expected, sent.toString());
        }
    }
}
