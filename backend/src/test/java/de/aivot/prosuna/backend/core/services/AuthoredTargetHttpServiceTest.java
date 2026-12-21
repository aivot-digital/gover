package de.aivot.prosuna.backend.core.services;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.exceptions.HttpResponseTooLargeException;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.http.client.FilteredHostException;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthoredTargetHttpServiceTest {
    private static final long LIMIT = 1024;

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/ok", exchange -> respond(exchange, 200, "ok".getBytes(StandardCharsets.UTF_8), false));
        server.createContext("/rejected", exchange -> respond(exchange, 422, "ungültig".getBytes(StandardCharsets.UTF_8), false));
        server.createContext("/at-limit", exchange -> respond(exchange, 200, new byte[(int) LIMIT], true));
        server.createContext("/large", exchange -> respond(exchange, 200, new byte[(int) LIMIT + 1], false));
        server.createContext("/large-chunked", exchange -> respond(exchange, 200, new byte[(int) LIMIT + 1], true));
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

    private ResponseEntity<byte[]> get(HttpService service, String path) throws HttpConnectionException {
        var uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
        return service.request(HttpMethod.GET, uri, null, null, LIMIT, null);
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
