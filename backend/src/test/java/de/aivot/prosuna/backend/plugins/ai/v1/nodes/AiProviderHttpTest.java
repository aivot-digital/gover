package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.core.models.HttpResponseImpl;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiProviderHttpTest {
    private final HttpClient client = mock(HttpClient.class);
    private final HttpRequest request = HttpRequest.newBuilder(URI.create("https://example.org/v1/models"))
            .timeout(Duration.ofMillis(20)).GET().build();

    @Test
    void cancelsAStalledResponseWhenTheDeadlineExpires() {
        var pending = new CompletableFuture<HttpResponse<byte[]>>();
        when(client.<byte[]>sendAsync(any(), any())).thenReturn(pending);
        var error = assertThrows(ExecutionException.class, () -> AiProviderHttp.send(client, request, 100));
        assertInstanceOf(TimeoutException.class, error.getCause());
        assertTrue(pending.isCancelled());
    }

    /** Storing the current step can take a while. The answer must not get more time because of it. */
    @Test
    void endsTheTransferAtTheDeadlineAlthoughNobodyWaitsForItYet() throws Exception {
        var headersSent = new CountDownLatch(1);
        var deadlineExpired = new CountDownLatch(1);
        var transferEnded = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var body = exchange.getResponseBody()) {
                body.write('{');
                body.flush();
                headersSent.countDown();
                deadlineExpired.await();
                while (true) {
                    body.write(' ');
                    body.flush();
                }
            } catch (IOException | InterruptedException exception) {
                transferEnded.countDown();
            }
        });
        server.start();
        try (var realClient = AiProviderHttp.client(Duration.ofSeconds(1))) {
            var started = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"))
                    .version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofMillis(500)).GET().build();
            var pending = AiProviderHttp.start(realClient, started, Integer.MAX_VALUE);
            assertTrue(headersSent.await(5, TimeUnit.SECONDS));

            Thread.sleep(600);

            assertTrue(pending.isDone());
            assertInstanceOf(TimeoutException.class, assertThrows(ExecutionException.class, () -> AiProviderHttp.await(pending)).getCause());
            deadlineExpired.countDown();
            assertTrue(transferEnded.await(5, TimeUnit.SECONDS));
        } finally {
            server.stop(0);
        }
    }

    /** At shutdown, the listener interrupts elements that take too long. */
    @Test
    void cancelsTheTransferIfTheThreadIsInterrupted() {
        var pending = new CompletableFuture<HttpResponse<byte[]>>();
        when(client.<byte[]>sendAsync(any(), any())).thenReturn(pending);
        var slow = HttpRequest.newBuilder(request.uri()).timeout(Duration.ofMinutes(1)).GET().build();
        Thread.currentThread().interrupt();
        assertThrows(InterruptedException.class, () -> AiProviderHttp.send(client, slow, 100));
        assertTrue(pending.isCancelled());
    }

    @Test
    void stopsReadingWhenTheCombinedChunksExceedTheLimit() {
        var subscription = mock(Flow.Subscription.class);
        when(client.<byte[]>sendAsync(any(), any())).thenAnswer(call -> {
            HttpResponse.BodyHandler<byte[]> handler = call.getArgument(1);
            var subscriber = handler.apply(mock(HttpResponse.ResponseInfo.class));
            subscriber.onSubscribe(subscription);
            subscriber.onNext(List.of(ByteBuffer.allocate(100)));
            verify(subscription, never()).cancel();
            subscriber.onNext(List.of(ByteBuffer.allocate(1)));
            return subscriber.getBody().thenApply(bytes -> new HttpResponseImpl<>(200, bytes))
                    .toCompletableFuture();
        });
        var error = assertThrows(ExecutionException.class, () -> AiProviderHttp.send(client, request, 100));
        assertInstanceOf(IOException.class, error.getCause());
        verify(subscription).cancel();
    }
}
