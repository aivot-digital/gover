package de.aivot.prosuna.backend.core.services;

import com.sun.net.httpserver.HttpServer;
import jakarta.annotation.Nonnull;
import okhttp3.Call;
import okhttp3.EventListener;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Timeout(20)
class GuardedOkHttpInterceptorTest {
    private final List<String> received = new CopyOnWriteArrayList<>();
    private final CountDownLatch answer = new CountDownLatch(1);
    private HttpServer server;
    private volatile int status = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            received.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (exchange.getRequestURI().getPath().equals("/slow")) {
                try {
                    answer.await();
                } catch (InterruptedException exception) {
                    throw new AssertionError(exception);
                }
            }
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.getResponseHeaders().add("Retry-After", "0");
            var body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        answer.countDown();
        server.stop(0);
    }

    /** Ending the task waits for the lock, so OkHttp must have accepted the request before the lock is released. */
    @Test
    void handsEachRequestOverWhileTheLockIsHeld() throws Exception {
        var locked = new AtomicBoolean();
        var accepted = new CopyOnWriteArrayList<Boolean>();
        try (var ignored = ExternalRequestGuard.startWith(request -> {
            locked.set(true);
            request.run();
            locked.set(false);
            return true;
        })) {
            var client = new OkHttpClient.Builder()
                    .eventListener(new EventListener() {
                        @Override
                        public void callStart(@Nonnull Call call) {
                            // A lock that is released too early is free by now.
                            LockSupport.parkNanos(20_000_000);
                            accepted.add(locked.get());
                        }
                    })
                    // Such an interceptor repeats requests in the client for S3.
                    .addInterceptor(chain -> {
                        chain.proceed(chain.request()).close();
                        return chain.proceed(chain.request());
                    })
                    .addInterceptor(new GuardedOkHttpInterceptor())
                    .build();
            try (var response = client.newCall(request("/").post(RequestBody.create("Akte", null)).build()).execute()) {
                assertEquals("ok", response.body().string());
            }
        }
        // The first entry is the call of the client itself, which nothing has checked yet.
        assertEquals(List.of(false, true, true), accepted);
        assertEquals(List.of("POST / Akte", "POST / Akte"), received);
    }

    /** OkHttp would follow the redirects and repeat the request after this answer of an unavailable server. */
    @ParameterizedTest
    @CsvSource({"GET, 302", "GET, 307", "POST, 307", "GET, 503", "PUT, 503", "GET, 408"})
    void sendsARequestExactlyOnce(String method, int status) throws Exception {
        this.status = status;
        try (var ignored = ExternalRequestGuard.startWith(GuardedOkHttpInterceptorTest::start);
             var response = client().newCall(request("/").method(method, method.equals("GET") ? null : RequestBody.create("Akte", null)).build()).execute()) {
            assertEquals(status, response.code());
        }
        assertEquals(1, received.size());
    }

    @Test
    void sendsNothingAfterTheTaskHasEnded() {
        try (var ignored = ExternalRequestGuard.startWith(request -> false)) {
            assertThrows(ExternalRequestGuard.RefusedException.class, () -> client().newCall(request("/").build()).execute());
        }
        assertEquals(List.of(), received);
    }

    /** OkHttp only sends five requests to a host at once. Others would wait and be sent long after their check. */
    @Test
    void sendsAllRequestsAtOnce() throws Exception {
        var checks = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
             var ignored = ExternalRequestGuard.startWith(request -> {
                 checks.incrementAndGet();
                 request.run();
                 return true;
             })) {
            var client = client();
            var calls = new CopyOnWriteArrayList<Future<Integer>>();
            for (int i = 0; i < 20; i++) {
                calls.add(executor.submit(() -> {
                    try (var response = client.newCall(request("/slow").build()).execute()) {
                        return response.code();
                    }
                }));
            }
            while (received.size() < 20) Thread.sleep(10);
            answer.countDown();
            for (var call : calls) assertEquals(200, call.get());
        }
        assertEquals(20, checks.get());
    }

    @ParameterizedTest(name = "limit of the whole call: {0}")
    @ValueSource(booleans = {true, false})
    void keepsTheTimeLimitsOfTheClient(boolean wholeCall) {
        try (var ignored = ExternalRequestGuard.startWith(GuardedOkHttpInterceptorTest::start)) {
            var limit = Duration.ofMillis(200);
            var client = (wholeCall ? client().newBuilder().callTimeout(limit) : client().newBuilder().readTimeout(limit)).build();

            var exception = assertThrows(InterruptedIOException.class, () -> client.newCall(request("/slow").build()).execute());

            if (!wholeCall) assertInstanceOf(SocketTimeoutException.class, exception);
        }
    }

    /** At shutdown, the listener interrupts elements that take too long. */
    @Test
    void stopsWaitingWhenItIsInterrupted() {
        try (var ignored = ExternalRequestGuard.startWith(GuardedOkHttpInterceptorTest::start)) {
            var client = client();
            Thread.currentThread().interrupt();
            assertThrows(InterruptedIOException.class, () -> client.newCall(request("/slow").build()).execute());
            assertEquals(true, Thread.interrupted());
        }
    }

    private static OkHttpClient client() {
        return new OkHttpClient.Builder().addInterceptor(new GuardedOkHttpInterceptor()).build();
    }

    private Request.Builder request(String path) {
        return new Request.Builder().url("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    private static boolean start(Runnable request) {
        request.run();
        return true;
    }
}
