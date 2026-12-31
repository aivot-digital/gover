package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import jakarta.annotation.Nonnull;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Transport for authenticated requests to the configured AI provider. */
final class AiProviderHttp {
    private AiProviderHttp() {}

    @Nonnull
    static HttpClient client(@Nonnull Duration connectTimeout) {
        // A redirect could send case data to a different endpoint than the one recorded in request.
        return HttpClient.newBuilder().connectTimeout(connectTimeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Nonnull
    static HttpResponse<byte[]> send(@Nonnull HttpClient client, @Nonnull HttpRequest request, int maxBytes)
            throws InterruptedException, ExecutionException, TimeoutException {
        return await(start(client, request, maxBytes), request);
    }

    /** Starts the request without waiting, so this can run while a lock is held. */
    @Nonnull
    static CompletableFuture<HttpResponse<byte[]>> start(@Nonnull HttpClient client, @Nonnull HttpRequest request, int maxBytes) {
        return client.sendAsync(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), maxBytes));
    }

    @Nonnull
    static HttpResponse<byte[]> await(@Nonnull CompletableFuture<HttpResponse<byte[]>> pending, @Nonnull HttpRequest request)
            throws InterruptedException, ExecutionException, TimeoutException {
        var timeout = request.timeout().orElseThrow();
        try {
            // Bound the complete transfer, including a stalled body after the headers arrived.
            return pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }
}
