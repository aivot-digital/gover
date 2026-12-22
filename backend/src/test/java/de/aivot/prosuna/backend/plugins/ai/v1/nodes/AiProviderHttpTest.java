package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.core.models.HttpResponseImpl;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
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
        assertThrows(TimeoutException.class, () -> AiProviderHttp.send(client, request, 100));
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
