package de.aivot.prosuna.backend.security.reporting;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CspReportServiceTest {
    private static final String PUBLIC_URL = "https://prosuna.example";
    private static final String SENTRY_URL = "https://ingest.example/api/42/security/?sentry_key=synthetic-key";
    private static final String LEGACY = """
            {"csp-report":{
              "document-uri":"https://prosuna.example:443/process/synthetic-case/tasks/synthetic-task?fixture=private",
              "blocked-uri":"https://nominatim.openstreetmap.org/search?address=synthetic-address",
              "effective-directive":"connect-src",
              "disposition":"report",
              "status-code":200,
              "original-policy":"synthetic-private-policy",
              "script-sample":"synthetic-private-text",
              "source-file":"https://prosuna.example/assets/private-file.js",
              "referrer":"https://prosuna.example/private-page"}}
            """;
    private static final String MODERN = """
            [
              {"type":"csp-violation","age":15,"user_agent":"synthetic-browser",
               "url":"https://prosuna.example/process/synthetic-envelope?fixture=private",
               "body":{"documentURL":"https://prosuna.example/process/synthetic-case/tasks/synthetic-task?fixture=private",
               "blockedURL":"https://synthetic-target.example/private-resource?fixture=private",
               "effectiveDirective":"connect-src","disposition":"report","statusCode":200,
               "sample":"synthetic-private-text","originalPolicy":"synthetic-private-policy"}},
              {"type":"network-error","body":{"documentURL":"https://prosuna.example/private-page"}}
            ]
            """;
    private final JsonMapper mapper = new JsonMapper();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final HttpClient client = mock(HttpClient.class);

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "modern", "webkit"})
    void forwardsOnlyTheSanitizedReportingApiShape(String format) throws Exception {
        @SuppressWarnings("unchecked")
        HttpResponse<Void> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(client.<Void>send(any(), any())).thenReturn(response);
        var service = service(SENTRY_URL);

        var input = switch (format) {
            case "legacy" -> bytes(LEGACY);
            case "modern" -> bytes(MODERN);
            case "webkit" -> bytes("""
                    {"type":"csp-violation","url":"https://prosuna.example/process/synthetic-envelope?fixture=private",
                     "body":{"documentURL":"https://prosuna.example/process/synthetic-case/tasks/synthetic-task?fixture=private",
                     "blockedURL":"https://synthetic-target.example/private-resource?fixture=private",
                     "effectiveDirective":"connect-src","disposition":"report","statusCode":200,
                     "sample":"synthetic-private-text","originalPolicy":"synthetic-private-policy"}}
                    """);
            default -> throw new AssertionError(format);
        };
        assertTrue(service.accept(input, "modern".equals(format)));

        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(request.capture(), any());
        assertEquals(URI.create(SENTRY_URL), request.getValue().uri());
        assertEquals("application/reports+json", request.getValue().headers().firstValue("Content-Type").orElseThrow());
        var blocked = "legacy".equals(format) ? "https://nominatim.openstreetmap.org" : "https://external.invalid";
        assertEquals(mapper.readTree("""
                [{
                  "type":"csp-violation","age":0,"user_agent":"",
                  "url":"https://prosuna.example/process/:instanceAccessKey/tasks/:taskAccessKey",
                  "body":{
                    "documentURL":"https://prosuna.example/process/:instanceAccessKey/tasks/:taskAccessKey",
                    "blockedURL":"%s","effectiveDirective":"connect-src",
                    "disposition":"report","statusCode":200,"originalPolicy":""
                  }
                }]
                """.formatted(blocked)), mapper.readTree(readBody(request.getValue())));
        assertEquals(1, countReports());
        assertEquals(1, metrics.get("prosuna.csp.forwarding").tag("outcome", "accepted").counter().count());
    }

    @Test
    void recordsOnlyLocalMetricsWithoutAnEndpoint() {
        assertTrue(service("").accept(bytes(LEGACY), false));
        assertEquals(1, countReports());
        verifyNoInteractions(client);
    }

    @Test
    void ignoresExtensionNoiseAndReportsFromOtherOrigins() {
        var service = service(SENTRY_URL);
        assertTrue(service.accept(bytes(LEGACY.replace(
                "https://prosuna.example/assets/private-file.js", "chrome-extension://extension-id/test.js")), false));
        assertTrue(service.accept(bytes(LEGACY.replace("https://prosuna.example:443", "https://other.example")), false));
        assertTrue(metrics.getMeters().isEmpty());
        verifyNoInteractions(client);
    }

    @Test
    void rejectsMalformedInputAndInvalidShapes() {
        var service = service(SENTRY_URL);
        assertFalse(service.accept(new byte[0], false));
        assertFalse(service.accept(bytes("null"), true));
        assertFalse(service.accept(bytes("{"), false));
        assertFalse(service.accept(bytes(LEGACY + "{}"), false));
        assertFalse(service.accept(bytes(LEGACY), true));
        verifyNoInteractions(client);
    }

    @Test
    void forwardsFirstTwentyCspEntriesAndCountsOnlyExcessCspEntries() throws Exception {
        @SuppressWarnings("unchecked")
        HttpResponse<Void> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(client.<Void>send(any(), any())).thenReturn(response);
        var input = IntStream.range(200, 225)
                .mapToObj(status -> """
                        {"type":"network-error"},
                        {"type":"csp-violation","body":{
                            "documentURL":"https://prosuna.example/",
                            "effectiveDirective":"connect-src","disposition":"report","statusCode":%d
                        }}
                        """.formatted(status))
                .collect(Collectors.joining(",", "[", "]"));

        assertTrue(service(SENTRY_URL).accept(bytes(input), true));

        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(request.capture(), any());
        var forwarded = mapper.readTree(readBody(request.getValue()));
        assertEquals(20, forwarded.size());
        for (int i = 0; i < forwarded.size(); i++) {
            assertEquals(200 + i, forwarded.get(i).path("body").path("statusCode").asInt());
        }
        assertEquals(20, countReports());
        assertEquals(5, metrics.get("prosuna.csp.reports.dropped").tag("reason", "batch_limit").counter().count());
    }

    @Test
    void countsDeliveryFailuresWithoutRetryingTheReport() throws Exception {
        when(client.send(any(), any())).thenThrow(new IOException("synthetic transport failure"));
        assertTrue(service(SENTRY_URL).accept(bytes(LEGACY), false));
        assertEquals(1, countReports());
        assertEquals(1, metrics.get("prosuna.csp.forwarding").tag("outcome", "failed").counter().count());
        verify(client).send(any(), any());
    }

    @Test
    void requiresAnHttpsSecurityEndpointFromServerConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> service("http://ingest.example/api/42/security/"));
        assertThrows(IllegalArgumentException.class, () -> service("https://ingest.example/api/42/envelope/"));
    }

    private CspReportService service(String endpoint) {
        return new CspReportService(mapper, metrics, PUBLIC_URL, endpoint, client);
    }

    private double countReports() {
        return metrics.get("prosuna.csp.reports")
                .tags("surface", "customer", "directive", "connect-src", "disposition", "report")
                .counter().count();
    }

    private static byte[] bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] readBody(HttpRequest request) throws Exception {
        var result = new CompletableFuture<byte[]>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            private final ByteArrayOutputStream body = new ByteArrayOutputStream();

            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                var bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                body.writeBytes(bytes);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onComplete() {
                result.complete(body.toByteArray());
            }
        });
        return result.get(2, TimeUnit.SECONDS);
    }
}
