package de.aivot.prosuna.backend.core.services;

import jakarta.annotation.Nonnull;
import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Sends each request of an OkHttp client as {@link ExternalRequestGuard} demands: it is checked and handed over under the
 * lock on the instance. Add it as the last interceptor of a client. The interceptors before it can repeat a request, and
 * each repetition is checked again. The interceptor belongs to the element on whose thread it was created.
 *
 * <p>OkHttp hands a request over before its interceptors run, so the rest of the chain is replaced with a client of its own.
 * This client has the settings of the chain, but sends a request exactly once: it neither follows redirects nor repeats a
 * request, and it keeps no connections that the server could have closed meanwhile.
 *
 * <p>A refused request fails with a {@link ExternalRequestGuard.RefusedException}. OkHttp passes it on only if the call is
 * executed on the thread of its caller. For other calls, an interceptor before this one must turn it into an IOException.
 */
public final class GuardedOkHttpInterceptor implements Interceptor {
    private static final ExecutorService THREADS = Executors.newVirtualThreadPerTaskExecutor();

    private final ExternalRequestGuard.Gate gate = ExternalRequestGuard.gate();

    @Nonnull
    @Override
    public Response intercept(@Nonnull Chain chain) throws IOException {
        if (gate.isOpen()) return chain.proceed(chain.request());

        var call = transport(chain).newCall(chain.request());
        call.timeout().timeout(chain.call().timeout().timeoutNanos(), TimeUnit.NANOSECONDS);
        var answer = new CompletableFuture<Response>();
        gate.dispatch(() -> {
            call.enqueue(new Callback() {
                @Override
                public void onResponse(@Nonnull Call ignored, @Nonnull Response response) {
                    answer.complete(response);
                }

                @Override
                public void onFailure(@Nonnull Call ignored, @Nonnull IOException failure) {
                    answer.completeExceptionally(failure);
                }
            });
            return null;
        });
        try {
            return answer.get();
        } catch (InterruptedException exception) {
            call.cancel();
            answer.thenAccept(Response::close);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting for the response");
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof IOException failure) throw failure;
            throw new IOException(exception.getCause());
        }
    }

    @Nonnull
    private static OkHttpClient transport(@Nonnull Chain chain) {
        // By default, requests wait for a free place per host, so they could be sent long after the check.
        var dispatcher = new Dispatcher(THREADS);
        dispatcher.setMaxRequests(Integer.MAX_VALUE);
        dispatcher.setMaxRequestsPerHost(Integer.MAX_VALUE);
        var client = new OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(new ConnectionPool(0, 1, TimeUnit.NANOSECONDS))
                .protocols(List.of(Protocol.HTTP_1_1))
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(chain.connectTimeoutMillis(), TimeUnit.MILLISECONDS)
                .readTimeout(chain.readTimeoutMillis(), TimeUnit.MILLISECONDS)
                .writeTimeout(chain.writeTimeoutMillis(), TimeUnit.MILLISECONDS)
                .dns(chain.getDns())
                .proxy(chain.getProxy())
                .proxySelector(chain.getProxySelector())
                // Without encryption, the whole request would be repeated to log in at the proxy.
                .proxyAuthenticator(chain.request().isHttps() ? chain.getProxyAuthenticator() : Authenticator.NONE)
                .cookieJar(chain.getCookieJar())
                .socketFactory(chain.getSocketFactory())
                .hostnameVerifier(chain.getHostnameVerifier())
                .certificatePinner(chain.getCertificatePinner())
                .eventListener(chain.getEventListener())
                .addNetworkInterceptor(GuardedOkHttpInterceptor::withoutRepetition);
        var certificates = chain.getX509TrustManagerOrNull();
        if (certificates != null) client.sslSocketFactory(chain.getSslSocketFactoryOrNull(), certificates);
        return client.build();
    }

    /** OkHttp repeats a request at once if an unavailable server sends this header with zero, whatever its settings are. */
    @Nonnull
    private static Response withoutRepetition(@Nonnull Chain chain) throws IOException {
        var response = chain.proceed(chain.request());
        return response.code() == 503 && response.header("Retry-After", "").matches("0+")
                ? response.newBuilder().removeHeader("Retry-After").build()
                : response;
    }
}
