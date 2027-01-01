package de.aivot.prosuna.backend.core.services;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Timeout(20)
class GuardedHttpClientTest {
    private final List<String> received = new CopyOnWriteArrayList<>();
    private final GuardedHttpClient client = new GuardedHttpClient(() -> transport().build(), true);
    private HttpServer server;
    // Another port is another origin.
    private HttpServer otherOrigin;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        otherOrigin = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        for (var origin : List.of(server, otherOrigin)) {
            origin.createContext("/", exchange -> {
                record(exchange);
                respond(exchange, 200, "ok".getBytes(StandardCharsets.UTF_8));
            });
            origin.start();
        }
    }

    @AfterEach
    void stop() {
        client.shutdownNow();
        server.stop(0);
        otherOrigin.stop(0);
    }

    /** Ending the task waits for the lock, so the transport must have accepted the request before the lock is released. */
    @Test
    void handsEachRequestOverWhileTheLockIsHeld() throws Exception {
        redirect(307, "/target");
        var locked = new AtomicBoolean();
        var handedOver = new CopyOnWriteArrayList<Boolean>();
        var recording = new GuardedHttpClient(() -> recording(() -> handedOver.add(locked.get())), true);
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            locked.set(true);
            request.run();
            locked.set(false);
            return true;
        })) {
            assertEquals("ok", recording.send(request("/redirect").POST(HttpRequest.BodyPublishers.ofString("Akte")).build(),
                    HttpResponse.BodyHandlers.ofString()).body());
        }
        assertEquals(List.of(true, true), handedOver);
        assertEquals(List.of("POST /redirect Akte", "POST /target Akte"), received);
    }

    /** The server answers the first request with a redirect after the task has ended. */
    @ParameterizedTest
    @CsvSource({"GET, 302", "POST, 302", "POST, 307", "PUT, 308"})
    void doesNotFollowARedirectAfterTheTaskHasEnded(String method, int status) {
        redirect(status, "/target");
        var checks = new AtomicInteger();
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (checks.incrementAndGet() > 1) return false;
            request.run();
            return true;
        })) {
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> client.send(
                    request("/redirect").method(method, HttpRequest.BodyPublishers.ofString("Akte")).build(), HttpResponse.BodyHandlers.ofString()));
        }
        assertEquals(List.of(method + " /redirect Akte"), received);
    }

    /** The client of the JDK repeats a GET request if the server has closed the connection that it kept. */
    @Test
    void doesNotRepeatARequestBecauseTheServerClosedAKeptConnection() throws Exception {
        try (var socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            // Answers the first request of each connection and drops the connection on the second one.
            Thread.ofVirtual().start(() -> {
                while (true) {
                    try {
                        var connection = socket.accept();
                        Thread.ofVirtual().start(() -> {
                            try (connection) {
                                var input = connection.getInputStream();
                                readHead(input);
                                received.add("first");
                                connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".getBytes(StandardCharsets.US_ASCII));
                                readHead(input);
                                received.add("second");
                            } catch (IOException ignored) {
                                // The client has closed the connection.
                            }
                        });
                    } catch (IOException closed) {
                        return;
                    }
                }
            });
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/")).build();
            // Without an element, the connection is kept, so the server sees the second request twice.
            client.send(request, HttpResponse.BodyHandlers.ofString());
            client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(List.of("first", "second", "first"), received);
            received.clear();

            var checks = new AtomicInteger();
            try (var ignored = ExternalRequestGuard.startWith(handoff -> {
                checks.incrementAndGet();
                handoff.run();
                return true;
            })) {
                client.send(request, HttpResponse.BodyHandlers.ofString());
                client.send(request, HttpResponse.BodyHandlers.ofString());
            }
            assertEquals(2, checks.get());
            assertEquals(List.of("first", "first"), received);
        }
    }

    /** The client of the JDK also repeats these requests on a new connection if the server has not answered at all. */
    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "POST"})
    void doesNotRepeatARequestThatTheServerDropsWithoutAnAnswer(String method) throws Exception {
        try (var socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                while (true) {
                    try (var connection = socket.accept()) {
                        readHead(connection.getInputStream());
                        received.add(method);
                    } catch (IOException exception) {
                        if (socket.isClosed()) return;
                    }
                }
            });
            var body = method.equals("POST") ? HttpRequest.BodyPublishers.ofString("Akte") : HttpRequest.BodyPublishers.noBody();
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/")).method(method, body).build();
            var checks = new AtomicInteger();
            // The task has ended once the server has seen the first request.
            ExternalRequestGuard.Starter endsAfterTheFirst = handoff -> {
                if (checks.incrementAndGet() > 1) return false;
                handoff.run();
                return true;
            };
            try (var ignored = ExternalRequestGuard.startWith(endsAfterTheFirst)) {
                assertThrows(IOException.class, () -> client.send(request, HttpResponse.BodyHandlers.ofString()));
            }
            assertEquals(1, checks.get());
            assertEquals(List.of(method), received);

            checks.set(0);
            received.clear();
            try (var ignored = ExternalRequestGuard.startWith(endsAfterTheFirst)) {
                // Callers treat this like any other broken connection.
                assertInstanceOf(IOException.class, assertThrows(ExecutionException.class,
                        () -> client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).get()).getCause());
            }
            assertEquals(1, checks.get());
            assertEquals(List.of(method), received);
        }
    }

    /** These are the rules of the client of the JDK for {@link HttpClient.Redirect#NORMAL}. */
    @ParameterizedTest
    @CsvSource({
            "301, GET, GET /target", "301, POST, GET /target", "301, PUT, PUT /target Akte",
            "302, POST, GET /target", "302, DELETE, DELETE /target Akte",
            "303, POST, GET /target", "303, PUT, GET /target",
            "307, POST, POST /target Akte", "308, POST, POST /target Akte", "308, PATCH, PATCH /target Akte",
    })
    void followsRedirectsLikeTheClientOfTheJdk(int status, String method, String expected) throws Exception {
        redirect(status, "/target");
        var body = method.equals("GET") ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString("Akte");
        var request = request("/redirect").method(method, body).build();

        var response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals("ok", response.body());
        assertEquals("/target", response.uri().getPath());
        assertEquals(expected, received.getLast());
        received.clear();
        try (var jdk = transport().followRedirects(HttpClient.Redirect.NORMAL).build()) {
            jdk.send(request, HttpResponse.BodyHandlers.ofString());
        }
        assertEquals(expected, received.getLast());
    }

    @Test
    void sendsCredentialsOnlyToTheSameOrigin() throws Exception {
        redirect(302, "/target");
        redirect(server, "/other", 302, url(otherOrigin, "/target"));

        client.send(request("/redirect").header("authorization", "Basic geheim").header("Cookie", "geheim").header("X-Name", "Wert").build(),
                HttpResponse.BodyHandlers.ofString());
        client.send(request("/other").header("authorization", "Basic geheim").header("Cookie", "geheim").header("X-Name", "Wert").build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(List.of("GET /redirect [Basic geheim] [geheim] [Wert]", "GET /target [Basic geheim] [geheim] [Wert]",
                "GET /other [Basic geheim] [geheim] [Wert]", "GET /target [Wert]"), received);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://%zz", "https://", "no url", ""})
    void reportsAnInvalidRedirectWithoutItsUrl(String location) {
        redirect(server, "/redirect", 302, location);

        var exception = assertThrows(ProtocolException.class, () -> client.send(request("/redirect").build(), HttpResponse.BodyHandlers.ofString()));

        assertEquals("The server redirected to an invalid URL.", exception.getMessage());
        assertNull(exception.getCause());
    }

    /** A redirect that is not followed is the response. An encrypted connection must not become an open one. */
    @Test
    void returnsRedirectsThatMustNotBeFollowed() throws Exception {
        redirect(server, "/other-scheme", 302, "ftp://127.0.0.1/target");
        redirect(server, "/loop", 302, "/loop");
        redirect(302, "/target");

        var otherScheme = client.send(request("/other-scheme").build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(302, otherScheme.statusCode());
        assertEquals("moved", otherScheme.body());
        received.clear();
        assertEquals(302, client.send(request("/loop").build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(5, received.size());

        try (var withoutRedirects = new GuardedHttpClient(() -> transport().build(), false)) {
            assertEquals(302, withoutRedirects.send(request("/redirect").build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        }

        var encrypted = HttpRequest.newBuilder(URI.create("https://musterstadt.example/")).build();
        var answers = new CopyOnWriteArrayList<URI>();
        var fake = fakeTransport((request, handler) -> {
            answers.add(request.uri());
            return redirectResponse(request, handler, url(server, "/target"));
        });
        assertEquals(302, new GuardedHttpClient(() -> fake, true).send(encrypted, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(List.of(encrypted.uri()), answers);
    }

    /** A response of any size could otherwise fill the memory before the redirect is followed. */
    @ParameterizedTest(name = "within an element: {0}")
    @ValueSource(booleans = {true, false})
    void doesNotReadTheResponseOfARedirect(boolean withinElement) throws Exception {
        var ended = new CompletableFuture<Boolean>();
        server.createContext("/endless", exchange -> {
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.sendResponseHeaders(302, 0);
            try (var output = exchange.getResponseBody()) {
                while (true) output.write(new byte[8192]);
            } catch (IOException exception) {
                ended.complete(true);
            }
        });
        try (var ignored = withinElement ? ExternalRequestGuard.startWith(GuardedHttpClientTest::start) : null) {
            assertEquals("ok", client.send(request("/endless").build(), HttpResponse.BodyHandlers.ofString()).body());
        }
        assertTrue(ended.get());
    }

    /** The connection of an element is closed after its request, but only once the response has been read. */
    @Test
    void readsALargeResponseOfAnElement() throws Exception {
        var content = new byte[5_000_000];
        for (int i = 0; i < content.length; i++) content[i] = (byte) i;
        server.createContext("/large", exchange -> respond(exchange, 200, content));
        try (var ignored = ExternalRequestGuard.startWith(GuardedHttpClientTest::start)) {
            for (int i = 0; i < 20; i++) {
                try (var body = client.send(request("/large").build(), HttpResponse.BodyHandlers.ofInputStream()).body()) {
                    Thread.sleep(5);
                    assertArrayEquals(content, body.readAllBytes());
                }
            }
        }
    }

    @Test
    void stopsARequestThatIsCancelled() throws Exception {
        var arrived = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        server.createContext("/slow", exchange -> {
            arrived.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                throw new AssertionError(exception);
            }
            exchange.getResponseHeaders().add("Location", "/target");
            respond(exchange, 302, new byte[0]);
        });
        try (var ignored = ExternalRequestGuard.startWith(GuardedHttpClientTest::start)) {
            var response = client.sendAsync(request("/slow").build(), HttpResponse.BodyHandlers.ofString());
            arrived.await();
            assertTrue(response.cancel(true));
            release.countDown();
            assertTrue(response.isCancelled());

            var waiting = Thread.currentThread();
            Thread.ofVirtual().start(waiting::interrupt);
            assertThrows(InterruptedException.class, () -> client.send(request("/slow").build(), HttpResponse.BodyHandlers.ofString()));
        }
        assertEquals(List.of(), received);
    }

    /** Ends a call whose next request still waits for its check. */
    @Test
    void sendsNoFurtherRequestOfACancelledCall() throws Exception {
        redirect(307, "/target");
        var checks = new AtomicInteger();
        var waits = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var released = new CountDownLatch(2);
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            if (checks.incrementAndGet() > 1) {
                waits.countDown();
                try {
                    cancelled.await();
                } catch (InterruptedException exception) {
                    throw new AssertionError(exception);
                }
            }
            request.run();
            released.countDown();
            return true;
        })) {
            var response = client.sendAsync(request("/redirect").build(), HttpResponse.BodyHandlers.ofString());
            waits.await();
            response.cancel(true);
            cancelled.countDown();
            released.await();
        }
        assertEquals(List.of("GET /redirect"), received);
    }

    @Test
    void reportsAFailedConnectionOfTheTransport() {
        server.stop(0);
        var request = request("/").build();

        assertThrows(ConnectException.class, () -> client.send(request, HttpResponse.BodyHandlers.ofString()));
        assertInstanceOf(ConnectException.class, assertThrows(ExecutionException.class,
                () -> client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).get()).getCause());
    }

    @Test
    void rejectsATransportThatSendsFurtherRequestsByItself() {
        assertThrows(IllegalArgumentException.class, () -> new GuardedHttpClient(
                () -> transport().followRedirects(HttpClient.Redirect.NORMAL).build(), true));
        assertThrows(IllegalArgumentException.class, () -> new GuardedHttpClient(
                () -> transport().version(HttpClient.Version.HTTP_2).build(), true));
    }

    private static boolean start(Runnable request) {
        request.run();
        return true;
    }

    private static HttpClient.Builder transport() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1);
    }

    /** Reports each request at the moment in which the transport accepts it. */
    private static HttpClient recording(Runnable onHandoff) {
        var transport = transport().build();
        return fakeTransport((request, handler) -> {
            // A lock that is released too early is free by now.
            Thread.sleep(20);
            onHandoff.run();
            return transport.sendAsync(request, handler);
        });
    }

    private static HttpClient fakeTransport(Transport transport) {
        var fake = mock(HttpClient.class);
        when(fake.version()).thenReturn(HttpClient.Version.HTTP_1_1);
        when(fake.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        when(fake.authenticator()).thenReturn(Optional.empty());
        when(fake.proxy()).thenReturn(Optional.empty());
        when(fake.sendAsync(any(), any())).thenAnswer(call -> transport.send(call.getArgument(0), call.getArgument(1)));
        return fake;
    }

    @SuppressWarnings("unchecked")
    private static CompletableFuture<?> redirectResponse(HttpRequest request, HttpResponse.BodyHandler<?> handler, String location) {
        var headers = HttpHeaders.of(Map.of("Location", List.of(location)), (name, value) -> true);
        var info = mock(HttpResponse.ResponseInfo.class);
        when(info.statusCode()).thenReturn(302);
        when(info.headers()).thenReturn(headers);
        handler.apply(info);
        var response = (HttpResponse<Object>) mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(302);
        return CompletableFuture.completedFuture(response);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(url(server, path)));
    }

    private static String url(HttpServer server, String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private void redirect(int status, String location) {
        redirect(server, "/redirect", status, location);
    }

    private void redirect(HttpServer origin, String path, int status, String location) {
        origin.createContext(path, exchange -> {
            record(exchange);
            if (!location.isEmpty()) exchange.getResponseHeaders().add("Location", location);
            respond(exchange, status, "moved".getBytes(StandardCharsets.UTF_8));
        });
    }

    private void record(HttpExchange exchange) throws IOException {
        var entry = new StringBuilder(exchange.getRequestMethod()).append(' ').append(exchange.getRequestURI());
        for (var name : List.of("Authorization", "Cookie", "X-Name")) {
            var values = exchange.getRequestHeaders().get(name);
            if (values != null) entry.append(' ').append(values);
        }
        var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        received.add(body.isEmpty() ? entry.toString() : entry.append(' ').append(body).toString());
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (var output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    private static void readHead(InputStream input) throws IOException {
        for (int matched = 0; matched < 4; ) {
            var next = input.read();
            if (next < 0) throw new IOException("closed");
            matched = next == "\r\n\r\n".charAt(matched) ? matched + 1 : next == '\r' ? 1 : 0;
        }
    }

    @FunctionalInterface
    private interface Transport {
        CompletableFuture<?> send(HttpRequest request, HttpResponse.BodyHandler<?> handler) throws InterruptedException;
    }
}
