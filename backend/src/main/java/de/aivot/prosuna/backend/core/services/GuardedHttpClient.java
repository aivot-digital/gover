package de.aivot.prosuna.backend.core.services;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProtocolException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.PushPromiseHandler;
import java.net.http.HttpResponse.ResponseInfo;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * The HTTP client of the JDK for requests that {@link ExternalRequestGuard} has to check. Each request on the wire is
 * checked and handed over under the lock on the instance, also each redirect that is followed.
 *
 * <p>The client of the JDK cannot do this itself: it follows redirects without asking, and it repeats a GET or HEAD request
 * if the server closes the connection before it answers. Redirects are therefore followed here. A request of an element gets
 * a connection of its own, which the server cannot have closed already, and its {@link SingleUseBody} stops the repetition.
 * The client of the JDK can then only connect again, which sends nothing of the request.
 */
public final class GuardedHttpClient extends HttpClient {
    // The same limit and the same headers as in the client of the JDK.
    private static final int MAX_REDIRECTS = 4;
    private static final Set<String> HEADERS_FOR_ONE_ORIGIN = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    static {
        HEADERS_FOR_ONE_ORIGIN.addAll(List.of("Authorization", "Cookie", "Host", "Origin", "Referer"));
    }

    private final Supplier<HttpClient> transports;
    private final boolean followRedirects;
    private final HttpClient shared;
    @Nullable
    private final Runnable onRedirect;

    /**
     * @param transports      creates clients of the JDK that use HTTP/1.1 and neither follow redirects nor answer a request
     *                        for credentials. With HTTP/2, they would repeat any request that the server has not processed.
     * @param followRedirects whether to follow redirects like {@link Redirect#NORMAL}
     */
    public GuardedHttpClient(@Nonnull Supplier<HttpClient> transports, boolean followRedirects) {
        this(transports, followRedirects, transports.get(), null);
        if (shared.version() != Version.HTTP_1_1 || shared.followRedirects() != Redirect.NEVER || shared.authenticator().isPresent()) {
            throw new IllegalArgumentException("The transport would send further requests by itself");
        }
    }

    private GuardedHttpClient(@Nonnull Supplier<HttpClient> transports, boolean followRedirects, @Nonnull HttpClient shared,
                              @Nullable Runnable onRedirect) {
        this.transports = transports;
        this.followRedirects = followRedirects;
        this.shared = shared;
        this.onRedirect = onRedirect;
    }

    /**
     * The same client, but it runs the action before it follows a redirect, also if the next request is then refused. The
     * caller learns this way that a server has already answered.
     */
    @Nonnull
    public GuardedHttpClient onRedirect(@Nullable Runnable action) {
        return new GuardedHttpClient(transports, followRedirects, shared, action);
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, BodyHandler<T> handler) throws IOException, InterruptedException {
        var response = sendAsync(request, handler);
        try {
            return response.get();
        } catch (InterruptedException exception) {
            response.cancel(true);
            throw exception;
        } catch (ExecutionException exception) {
            switch (exception.getCause()) {
                case IOException failure -> throw failure;
                case RuntimeException failure -> throw failure;
                default -> throw new IOException(exception.getCause());
            }
        }
    }

    /** Returns once the first request is handed over. Further requests need a check of their own, which can take a while. */
    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, BodyHandler<T> handler) {
        var exchange = new Exchange<>(handler);
        exchange.send(request, 0);
        return exchange;
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, BodyHandler<T> handler, PushPromiseHandler<T> pushPromiseHandler) {
        // HTTP/1.1 has no push promises.
        return sendAsync(request, handler);
    }

    private final class Exchange<T> extends CompletableFuture<HttpResponse<T>> {
        private final ExternalRequestGuard.Gate gate = ExternalRequestGuard.gate();
        private final BodyHandler<T> handler;
        private volatile CompletableFuture<HttpResponse<T>> running;
        // Both belong to the running request. At most one of them is set.
        @Nullable
        private volatile HttpRequest next;
        @Nullable
        private volatile ProtocolException invalidRedirect;

        private Exchange(@Nonnull BodyHandler<T> handler) {
            this.handler = handler;
        }

        private void send(@Nonnull HttpRequest request, int redirects) {
            next = null;
            // An address filter resolves the host when the transport accepts the request. Doing it here first keeps this
            // out of the lock, because the answer is then known.
            shared.proxy().ifPresent(selector -> selector.select(request.uri()));
            // shortcut: a new connection for each request of an element; keep one per element if they send many.
            var transport = gate.isOpen() ? shared : transports.get();
            try {
                running = gate.dispatch(() -> {
                    if (isDone()) throw new CancellationException();
                    return transport.sendAsync(gate.isOpen() ? request : withoutRepetition(request), response -> {
                        try {
                            if (followRedirects && redirects < MAX_REDIRECTS) next = redirected(request, response);
                        } catch (ProtocolException exception) {
                            invalidRedirect = exception;
                        }
                        return next == null && invalidRedirect == null ? handler.apply(response) : new DiscardedBody<>();
                    });
                });
            } finally {
                // Requests that were handed over still run to completion.
                if (transport != shared) transport.shutdown();
            }
            if (isDone()) running.cancel(true);

            running.whenComplete((response, failure) -> {
                if (failure != null) {
                    var cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
                    completeExceptionally(cause instanceof UncheckedIOException ? cause.getCause() : cause);
                } else if (invalidRedirect != null) {
                    completeExceptionally(invalidRedirect);
                } else if (next == null) {
                    complete(response);
                } else {
                    var target = next;
                    // The check can take a while, but this thread belongs to the transport.
                    Thread.ofVirtual().name("http-redirect").start(() -> {
                        try {
                            if (onRedirect != null) onRedirect.run();
                            send(target, redirects + 1);
                        } catch (Throwable exception) {
                            completeExceptionally(exception);
                        }
                    });
                }
            });
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            var cancelled = super.cancel(mayInterruptIfRunning);
            // The connection of a completed request can already belong to another one.
            if (cancelled && running != null) running.cancel(mayInterruptIfRunning);
            return cancelled;
        }
    }

    /** The request that follows a redirect with the rules of the JDK, or {@code null} if the response is the answer. */
    @Nullable
    private static HttpRequest redirected(@Nonnull HttpRequest request, @Nonnull ResponseInfo response) throws ProtocolException {
        var status = response.statusCode();
        if (!Set.of(301, 302, 303, 307, 308).contains(status)) return null;
        var source = request.uri();
        try {
            var target = source.resolve(response.headers().firstValue("Location").map(URI::create).orElseThrow(IllegalArgumentException::new));
            if (!"https".equalsIgnoreCase(target.getScheme()) && !source.getScheme().equalsIgnoreCase(target.getScheme())) return null;

            var sameOrigin = source.getScheme().equalsIgnoreCase(target.getScheme())
                    && Objects.equals(source.getRawAuthority(), target.getRawAuthority());
            var builder = HttpRequest
                    .newBuilder(request, (name, value) -> sameOrigin || !HEADERS_FOR_ONE_ORIGIN.contains(name))
                    .uri(target);
            var withoutBody = status == 303 || (status < 303 && request.method().equals("POST"));
            return (withoutBody ? builder.GET() : builder).build();
        } catch (IllegalArgumentException exception) {
            // The cause would quote the URL, which can hold credentials.
            throw new ProtocolException("The server redirected to an invalid URL.");
        }
    }

    /** The client of the JDK repeats only these methods by itself. */
    @Nonnull
    private static HttpRequest withoutRepetition(@Nonnull HttpRequest request) {
        if (!Set.of("GET", "HEAD").contains(request.method())) return request;
        var body = new SingleUseBody(request.bodyPublisher().orElseGet(HttpRequest.BodyPublishers::noBody), new AtomicBoolean());
        return HttpRequest.newBuilder(request, (name, value) -> true).method(request.method(), body).build();
    }

    /**
     * Fails when the client of the JDK prepares the same request a second time. It asks for the length once for each
     * attempt, directly before it writes the request, and has no setting for a single client that turns repetitions off.
     */
    private record SingleUseBody(@Nonnull BodyPublisher body, @Nonnull AtomicBoolean used) implements BodyPublisher {
        @Override
        public long contentLength() {
            if (used.getAndSet(true)) {
                throw new UncheckedIOException(new IOException("The server closed the connection without an answer"));
            }
            return body.contentLength();
        }

        @Override
        public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
            body.subscribe(subscriber);
        }
    }

    /** Ends the response of a redirect without reading it, because it can be of any size. */
    private static final class DiscardedBody<T> implements BodySubscriber<T> {
        @Override
        public CompletionStage<T> getBody() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.cancel();
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
        }

        @Override
        public void onError(Throwable throwable) {
        }

        @Override
        public void onComplete() {
        }
    }

    // region The settings and the lifecycle of the transport

    @Override
    public Optional<CookieHandler> cookieHandler() {
        return shared.cookieHandler();
    }

    @Override
    public Optional<Duration> connectTimeout() {
        return shared.connectTimeout();
    }

    @Override
    public Redirect followRedirects() {
        return followRedirects ? Redirect.NORMAL : Redirect.NEVER;
    }

    @Override
    public Optional<ProxySelector> proxy() {
        return shared.proxy();
    }

    @Override
    public SSLContext sslContext() {
        return shared.sslContext();
    }

    @Override
    public SSLParameters sslParameters() {
        return shared.sslParameters();
    }

    @Override
    public Optional<Authenticator> authenticator() {
        return shared.authenticator();
    }

    @Override
    public Version version() {
        return shared.version();
    }

    @Override
    public Optional<Executor> executor() {
        return shared.executor();
    }

    @Override
    public void shutdown() {
        shared.shutdown();
    }

    @Override
    public boolean awaitTermination(Duration duration) throws InterruptedException {
        return shared.awaitTermination(duration);
    }

    @Override
    public boolean isTerminated() {
        return shared.isTerminated();
    }

    @Override
    public void shutdownNow() {
        shared.shutdownNow();
    }

    // endregion
}
