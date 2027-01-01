package de.aivot.prosuna.backend.core.services;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.exceptions.HttpResponseTooLargeException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.http.client.FilteredHostException;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthoredTargetHttpServiceTest {
    private static final long LIMIT = 1024;

    private HttpServer server;
    // Another port is another origin.
    private HttpServer otherOrigin;
    private final Map<String, String> receivedHeaders = new ConcurrentHashMap<>();
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/ok", exchange -> respond(exchange, 200, "ok".getBytes(StandardCharsets.UTF_8), false));
        server.createContext("/rejected", exchange -> respond(exchange, 422, "ungültig".getBytes(StandardCharsets.UTF_8), false));
        server.createContext("/at-limit", exchange -> respond(exchange, 200, new byte[(int) LIMIT], true));
        server.createContext("/large", exchange -> respond(exchange, 200, new byte[(int) LIMIT + 1], false));
        server.createContext("/large-chunked", exchange -> respond(exchange, 200, new byte[(int) LIMIT + 1], true));
        server.createContext("/not-modified", exchange -> {
            exchange.getResponseHeaders().add("Content-Length", String.valueOf(LIMIT + 1));
            exchange.sendResponseHeaders(304, -1);
            exchange.close();
        });
        otherOrigin = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        otherOrigin.createContext("/ok", exchange -> {
            for (var name : List.of("Authorization", "X-API-Key")) {
                if (exchange.getRequestHeaders().containsKey(name)) {
                    receivedHeaders.put(name, exchange.getRequestHeaders().getFirst(name));
                }
            }
            respond(exchange, 200, "ok".getBytes(StandardCharsets.UTF_8), false);
        });
        otherOrigin.start();
        server.createContext("/other-origin", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + otherOrigin.getAddress().getPort() + "/ok");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/redirect", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Location", "http://127.0.0.2:" + server.getAddress().getPort() + "/ok");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        otherOrigin.stop(0);
    }

    @Test
    void request_ShouldBlockLoopbackByDefault() {
        var service = new AuthoredTargetHttpService(properties(List.of(), List.of()));

        var exception = assertThrows(HttpConnectionException.class, () -> get(service, "/ok"));

        assertEquals("127.0.0.1", assertInstanceOf(FilteredHostException.class, exception.getCause()).getHost());
        assertEquals(0, requests.get());
    }

    @Test
    void request_ShouldReachAllowedAddressesAndReturnErrorStatuses() throws Exception {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.0/8"), List.of()));

        var response = get(service, "/rejected");

        assertEquals(422, response.getStatusCode().value());
        assertArrayEquals("ungültig".getBytes(StandardCharsets.UTF_8), response.getBody());
    }

    @Test
    void request_ShouldLetBlockedAddressesWinOverAllowedOnes() {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.0/8"), List.of("127.0.0.1")));

        assertThrows(HttpConnectionException.class, () -> get(service, "/ok"));
        assertEquals(0, requests.get());
    }

    @Test
    void request_ShouldBlockRedirectsToAddressesThatAreNotAllowed() {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.1"), List.of()));

        var exception = assertThrows(HttpConnectionException.class, () -> get(service, "/redirect"));

        assertEquals("127.0.0.2", assertInstanceOf(FilteredHostException.class, exception.getCause()).getHost());
        assertEquals(1, requests.get());
    }

    @Test
    void request_ShouldNotFilterThePlatformsOwnClient() throws Exception {
        var service = new HttpService(properties(List.of(), List.of()));

        assertEquals(200, get(service, "/ok").getStatusCode().value());
    }

    @Test
    void request_ShouldReadResponsesUpToTheLimit() throws Exception {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.1"), List.of()));

        assertEquals(LIMIT, get(service, "/at-limit").getBody().length);
        assertEquals(LIMIT, assertThrows(HttpResponseTooLargeException.class, () -> get(service, "/large")).getMaxResponseBytes());
        assertEquals(LIMIT, assertThrows(HttpResponseTooLargeException.class, () -> get(service, "/large-chunked")).getMaxResponseBytes());
    }

    @Test
    void request_ShouldAcceptANotModifiedResponseThatNamesTheSizeOfTheUnchangedResource() throws Exception {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.1"), List.of()));

        assertEquals(304, get(service, "/not-modified").getStatusCode().value());
    }

    @Test
    void request_ShouldReturnTheRedirectInsteadOfFollowingItWithSecretHeaders() throws Exception {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.1"), List.of()));

        var response = get(service, "/other-origin", HttpServiceHeaders.create().with("X-API-Key", "geheim"), false);

        assertEquals(302, response.getStatusCode().value());
        assertEquals(1, requests.get());
        assertEquals(Map.of(), receivedHeaders);
    }

    @Test
    void request_ShouldNotSendAuthorizationToAnotherOrigin() throws Exception {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.1"), List.of()));

        var response = get(service, "/other-origin", HttpServiceHeaders.create().withAuthorizationBearer("geheim"), true);

        // The client drops the header, which the HTTP process element relies on for basic and bearer credentials.
        assertEquals(200, response.getStatusCode().value());
        assertEquals(2, requests.get());
        assertEquals(Map.of(), receivedHeaders);
    }

    /** The rules of the JDK client, which followed the redirects before. */
    @ParameterizedTest
    @CsvSource({
            "POST, 301, GET, ''", "POST, 302, GET, ''", "POST, 303, GET, ''", "POST, 307, POST, Inhalt", "POST, 308, POST, Inhalt",
            "PUT, 301, PUT, Inhalt", "PUT, 302, PUT, Inhalt", "PUT, 303, GET, ''", "PUT, 307, PUT, Inhalt",
    })
    void request_ShouldFollowRedirectsLikeTheJdkClient(String method, int status, String nextMethod, String nextBody) throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "target");
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.createContext("/target", exchange -> {
            received.add(exchange.getRequestMethod());
            received.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            received.add(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, "ok".getBytes(StandardCharsets.UTF_8), false);
        });
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.1"), List.of()));

        var response = service.request(HttpMethod.valueOf(method), uri("/moved"), "Inhalt",
                HttpServiceHeaders.create().withAuthorizationBearer("geheim"), LIMIT, null, requests::incrementAndGet);

        assertEquals(200, response.getStatusCode().value());
        assertEquals(List.of(nextMethod, nextBody, "Bearer geheim"), received);
        assertEquals(2, requests.get());
    }

    @ParameterizedTest
    @CsvSource({"/loop, 5", "ftp://127.0.0.1/, 1"})
    void request_ShouldReturnARedirectThatItDoesNotFollow(String location, int expectedRequests) throws Exception {
        server.createContext("/loop", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.1"), List.of()));

        assertEquals(302, get(service, "/loop").getStatusCode().value());
        assertEquals(expectedRequests, requests.get());
    }

    /** The body takes a while to prepare, and the task of the element ends meanwhile. */
    @Test
    void request_ShouldNotSendAnythingIfTheTaskEndsWhileTheRequestIsPrepared() throws Exception {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.0/8"), List.of()));
        var uri = uri("/ok");
        var ended = new AtomicBoolean();
        var body = new ByteArrayResource("Akte".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public long contentLength() {
                ended.set(true);
                return super.contentLength();
            }
        };
        List<Executable> calls = List.of(
                () -> service.request(HttpMethod.POST, uri, body, null),
                () -> service.request(HttpMethod.POST, uri, body, null, LIMIT, null, () -> {}),
                () -> service.request(HttpMethod.POST, uri, body, null, LIMIT, null, null),
                () -> service.request(HttpMethod.POST, uri, body, null, LIMIT, SslBundle.of(null), () -> {}),
                () -> service.postMultipart(uri, new MultipartUtils.MultipartBodyPublisher().addPart("files", "akte.txt", "Akte")),
                () -> service.get(uri),
                () -> service.post(uri, "Akte"),
                () -> service.put(uri, "Akte", String.class),
                () -> service.delete(uri, null));
        for (var call : calls) {
            // The calls without a slow body find the task of the previous one ended.
            if (calls.indexOf(call) < 4) ended.set(false);
            try (var ignored = ExternalRequestGuard.startWith(request -> {
                if (ended.get()) return false;
                request.run();
                return true;
            })) {
                assertThrows(ExternalRequestGuard.RefusedException.class, call);
            }
        }
        assertEquals(0, requests.get());

        service.request(HttpMethod.POST, uri, body, null);
        assertEquals(1, requests.get());
    }

    /** The server answers with a redirect after the task has ended. Each variant of the client must check the next request. */
    @Test
    void request_ShouldNotFollowARedirectAfterTheTaskHasEnded() {
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.0/8"), List.of()));
        var uri = uri("/other-origin");
        var redirects = new AtomicInteger();
        List<Executable> calls = List.of(
                () -> service.get(uri),
                () -> service.post(uri, "Akte"),
                () -> service.request(HttpMethod.PUT, uri, "Akte", null, LIMIT, null, redirects::incrementAndGet),
                () -> service.request(HttpMethod.PUT, uri, "Akte", null, LIMIT, SslBundle.of(null), redirects::incrementAndGet));
        for (var call : calls) {
            requests.set(0);
            var checks = new AtomicInteger();
            try (var ignored = ExternalRequestGuard.startWith(request -> {
                if (checks.incrementAndGet() > 1) return false;
                request.run();
                return true;
            })) {
                assertThrows(ExternalRequestGuard.RefusedException.class, call);
            }
            assertEquals(1, requests.get());
        }
        // The caller learns that the first server has answered, although the next request was refused.
        assertEquals(2, redirects.get());
    }

    /** The limit protects the memory, and nothing keeps the body of a redirect that is followed. */
    @Test
    void request_ShouldApplyTheLimitOnlyToTheResponseItReturns() throws Exception {
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", exchange.getRequestURI().getQuery());
            respond(exchange, 302, new byte[(int) LIMIT * 2], false);
        });
        var service = new AuthoredTargetHttpService(properties(List.of("127.0.0.1"), List.of()));

        assertArrayEquals("ok".getBytes(StandardCharsets.UTF_8), get(service, "/moved?/ok").getBody());
        assertEquals(2, requests.get());
        assertThrows(HttpResponseTooLargeException.class, () -> get(service, "/moved?/large"));
        assertThrows(HttpResponseTooLargeException.class, () -> get(service, "/moved?/ok", null, false));
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    private ResponseEntity<byte[]> get(HttpService service, String path) throws HttpConnectionException {
        return get(service, path, null, true);
    }

    private ResponseEntity<byte[]> get(HttpService service,
                                       String path,
                                       HttpServiceHeaders headers,
                                       boolean followRedirects) throws HttpConnectionException {
        return service.request(HttpMethod.GET, uri(path), null, headers, LIMIT, null, followRedirects ? () -> {} : null);
    }

    private void respond(HttpExchange exchange, int status, byte[] body, boolean chunked) throws IOException {
        requests.incrementAndGet();
        // A response length of 0 makes the server send the body chunked, without a Content-Length.
        exchange.sendResponseHeaders(status, chunked ? 0 : body.length);
        try (var output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    private static HttpServiceProperties properties(List<String> allowed, List<String> blocked) {
        var properties = new HttpServiceProperties();
        properties.setConnectionTimeoutSeconds(2);
        properties.setReadTimeoutSeconds(5);
        properties.setAllowedAddresses(allowed);
        properties.setBlockedAddresses(blocked);
        return properties;
    }
}
