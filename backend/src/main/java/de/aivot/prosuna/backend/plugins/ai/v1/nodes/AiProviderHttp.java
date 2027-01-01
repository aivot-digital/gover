package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import jakarta.annotation.Nonnull;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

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
            throws InterruptedException, ExecutionException {
        return await(start(client, request, maxBytes));
    }

    /**
     * Starts the request without waiting, so this can run while a lock is held. The time limit of the request starts now and
     * covers the complete transfer, including a stalled body after the headers arrived. It does not depend on when the
     * caller begins to wait.
     */
    @Nonnull
    static CompletableFuture<HttpResponse<byte[]>> start(@Nonnull HttpClient client, @Nonnull HttpRequest request, int maxBytes) {
        var exchange = client.sendAsync(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), maxBytes));
        var pending = exchange.copy().orTimeout(request.timeout().orElseThrow().toMillis(), TimeUnit.MILLISECONDS);
        pending.whenComplete((response, failure) -> {
            if (failure != null) exchange.cancel(true);
        });
        return pending;
    }

    @Nonnull
    static HttpResponse<byte[]> await(@Nonnull CompletableFuture<HttpResponse<byte[]>> pending)
            throws InterruptedException, ExecutionException {
        try {
            return pending.get();
        } finally {
            // Ends the transfer if this thread was interrupted.
            pending.cancel(true);
        }
    }
}
