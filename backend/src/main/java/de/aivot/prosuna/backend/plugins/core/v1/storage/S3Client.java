package de.aivot.prosuna.backend.plugins.core.v1.storage;

import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.GuardedOkHttpInterceptor;
import io.minio.BucketExistsArgs;
import io.minio.CopyObjectArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.Http;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.RemoveObjectsArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.MinioException;
import io.minio.messages.DeleteResult;
import io.minio.messages.Item;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import okhttp3.Call;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Response;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The client through which the S3 storage provider sends every request. It reports a connection that failed or broke
 * off as a {@link ConnectionFailedException}.
 * <p>
 * The MinIO client reports the answers of the storage as a {@link MinioException}, but a failed connection as an
 * unchecked {@link IllegalStateException}. Left as it is, that exception passes every handler of the provider and
 * reaches users as an internal error with the technical message of the HTTP client. The provider can only send the
 * requests this client offers, so none of them can leave out the translation.
 * <p>
 * The MinIO client also shortens the failure: of a failure with a cause it only keeps the cause. A time limit of the
 * HTTP client then arrives as a closed socket and an untrusted certificate as a certificate error outside of any
 * connection. {@link #newHttpClient()} therefore records the failure where the request is sent.
 */
final class S3Client {
    /** How long each step of removing the parts of a failed upload may take. */
    private static final int REMOVAL_TIMEOUT_SECONDS = 10;

    private final MinioClient client;
    @Nullable
    private final OkHttpClient httpClient;

    S3Client(@Nonnull MinioClient client) {
        this(client, null);
    }

    /** With the HTTP client of the MinIO client, an interruption also ends the request that is waited for. */
    S3Client(@Nonnull MinioClient client, @Nullable OkHttpClient httpClient) {
        this.client = client;
        this.httpClient = httpClient;
    }

    /**
     * Creates the HTTP client for the MinIO client of a storage provider. It hands a failed connection on in a form
     * the MinIO client passes through unchanged, so that this client can report the whole failure.
     * <p>
     * One call of the MinIO client can send several requests, for example to look up the region of the bucket first, and
     * it sends them on threads of its own. The last interceptor checks each of them, also each repetition, and only lets
     * the removal of uploaded parts pass.
     */
    @Nonnull
    static OkHttpClient newHttpClient() {
        return Http
                .newDefaultClient()
                .newBuilder()
                .addInterceptor(chain -> {
                    try {
                        return chain.proceed(chain.request());
                    } catch (IOException e) {
                        throw new FailedExchange(e);
                    } catch (RuntimeException e) {
                        // The HTTP client only hands an IOException on to the caller. Others end its thread.
                        throw new FailedExchange(new IOException(e));
                    }
                })
                .addInterceptor(new Exchanges())
                .build();
    }

    boolean bucketExists(@Nonnull BucketExistsArgs args) throws MinioException {
        return send(() -> client.bucketExists(args));
    }

    void putObject(@Nonnull PutObjectArgs args) throws MinioException {
        send(() -> client.putObject(args));
    }

    void removeObject(@Nonnull RemoveObjectArgs args) throws MinioException {
        send(() -> {
            client.removeObject(args);
            return null;
        });
    }

    @Nonnull
    StatObjectResponse statObject(@Nonnull StatObjectArgs args) throws MinioException {
        return send(() -> client.statObject(args));
    }

    void copyObject(@Nonnull CopyObjectArgs args) throws MinioException {
        send(() -> client.copyObject(args));
    }

    @Nonnull
    GetObjectResponse getObject(@Nonnull GetObjectArgs args) throws MinioException {
        return send(() -> client.getObject(args));
    }

    /**
     * Lists objects. The storage is only asked while the entries are read, so a failure of that request is delivered
     * as the last entry: its {@link Result#get()} throws the failure.
     */
    @Nonnull
    Iterable<Result<Item>> listObjects(@Nonnull ListObjectsArgs args) {
        return () -> new Entries<>(() -> client.listObjects(args));
    }

    /**
     * Removes objects. The storage is only asked while the entries are read, which name the objects that could not
     * be removed; a failure of that request is delivered as the last entry.
     */
    @Nonnull
    Iterable<Result<DeleteResult.Error>> removeObjects(@Nonnull RemoveObjectsArgs args) {
        return () -> new Entries<>(() -> client.removeObjects(args));
    }

    private <T> T send(@Nonnull Request<T> request) throws MinioException {
        try {
            return httpClient == null ? request.send() : sendInterruptibly(httpClient, request);
        } catch (IllegalStateException e) {
            var connectionFailure = asConnectionFailure(e);
            if (connectionFailure == null) {
                throw e;
            }
            throw connectionFailure;
        }
    }

    /**
     * The MinIO client ignores an interruption while it waits. A file that the caller has given up would still be sent,
     * for as long as the storage accepts any of it.
     */
    private static <T> T sendInterruptibly(@Nonnull OkHttpClient httpClient, @Nonnull Request<T> request) throws MinioException {
        var answer = new FutureTask<>(request::send);
        Thread.ofVirtual().name("s3-request").start(answer);
        try {
            return answer.get();
        } catch (InterruptedException e) {
            for (var interceptor : httpClient.interceptors()) {
                if (interceptor instanceof Exchanges exchanges) exchanges.giveUp();
            }
            // The removal of uploaded parts can have started already.
            Stream.of(httpClient.dispatcher().queuedCalls(), httpClient.dispatcher().runningCalls())
                    .flatMap(List::stream)
                    .filter(call -> !removesParts(call.request()))
                    .forEach(Call::cancel);
            Thread.currentThread().interrupt();
            throw new ConnectionFailedException(new InterruptedIOException("The request was interrupted"));
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case MinioException failure -> throw failure;
                case RuntimeException failure -> throw failure;
                case Error failure -> throw failure;
                default -> throw new IllegalStateException(e.getCause());
            }
        }
    }

    /** Returns the failed connection an exception of the MinIO client stands for, or {@code null} if it is none. */
    @Nullable
    private static ConnectionFailedException asConnectionFailure(@Nonnull IllegalStateException exception) {
        // A request that was not sent because its task has ended is no failure of the connection.
        ExternalRequestGuard.requireNoneRefused();
        if (exception.getCause() instanceof FailedExchange exchange) {
            return new ConnectionFailedException(exchange.failure);
        }
        // The MinIO client can also fail outside the exchange itself, for example while it reads an answer.
        if (exception.getCause() instanceof IOException connectionFailure) {
            return new ConnectionFailedException(connectionFailure);
        }
        return null;
    }

    private static boolean removesParts(@Nonnull okhttp3.Request request) {
        return request.method().equals("DELETE") && request.url().queryParameter("uploadId") != null;
    }

    /**
     * Sends the requests of one client, each checked by the {@link GuardedOkHttpInterceptor}, until the caller gives them
     * up. The MinIO client reacts to a failed upload of several parts with a request that removes the parts which the
     * storage has already received. This request is always sent: it only undoes the upload with its ID, and without it
     * the parts would use space in the bucket although no file refers to them.
     */
    private static final class Exchanges implements Interceptor {
        private final GuardedOkHttpInterceptor guard = new GuardedOkHttpInterceptor();
        private final Set<Thread> waiting = new HashSet<>();
        private boolean givenUp;

        @Nonnull
        @Override
        public Response intercept(@Nonnull Chain chain) throws IOException {
            if (removesParts(chain.request())) {
                // Operators can disable the limits of the client, and the caller can still wait for this request.
                return chain
                        .withConnectTimeout(REMOVAL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .withWriteTimeout(REMOVAL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .withReadTimeout(REMOVAL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .proceed(chain.request());
            }
            begin();
            try {
                return guard.intercept(chain);
            } finally {
                end();
            }
        }

        private synchronized void begin() throws IOException {
            if (givenUp) throw new InterruptedIOException("The caller no longer waits for this request");
            waiting.add(Thread.currentThread());
        }

        private synchronized void end() {
            waiting.remove(Thread.currentThread());
        }

        /**
         * Within an element, a thread waits for a request of its own, which only the interruption of this thread ends. The
         * lock keeps the interruption from reaching a thread that already sends the next request.
         */
        private synchronized void giveUp() {
            givenUp = true;
            waiting.forEach(Thread::interrupt);
        }
    }

    @FunctionalInterface
    private interface Request<T> {
        T send() throws MinioException;
    }

    /**
     * The entries of a request that is sent while they are read. An iterator cannot fail with a checked exception,
     * so a failed connection ends the entries with one that carries the failure.
     */
    private static final class Entries<T> implements Iterator<Result<T>> {
        private final Supplier<Iterable<Result<T>>> request;
        @Nullable
        private Iterator<Result<T>> entries;
        @Nullable
        private ConnectionFailedException pendingFailure;
        private boolean ended;

        private Entries(@Nonnull Supplier<Iterable<Result<T>>> request) {
            this.request = request;
        }

        @Override
        public boolean hasNext() {
            if (pendingFailure != null) {
                return true;
            }
            if (ended) {
                return false;
            }
            try {
                if (entries == null) {
                    entries = request.get().iterator();
                }
                return entries.hasNext();
            } catch (IllegalStateException e) {
                pendingFailure = asConnectionFailure(e);
                if (pendingFailure == null) {
                    throw e;
                }
                return true;
            }
        }

        @Override
        public Result<T> next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            if (pendingFailure != null) {
                return failedWith(pendingFailure);
            }
            try {
                return entries.next();
            } catch (IllegalStateException e) {
                var connectionFailure = asConnectionFailure(e);
                if (connectionFailure == null) {
                    throw e;
                }
                return failedWith(connectionFailure);
            }
        }

        @Nonnull
        private Result<T> failedWith(@Nonnull ConnectionFailedException failure) {
            pendingFailure = null;
            ended = true;
            return new Result<>(failure);
        }
    }

    /**
     * Carries the failure of an exchange through the MinIO client. It has no cause on purpose, because the MinIO
     * client would otherwise keep the cause instead of this exception.
     */
    private static final class FailedExchange extends IOException {
        private final IOException failure;

        private FailedExchange(@Nonnull IOException failure) {
            super(failure.getMessage());
            this.failure = failure;
        }
    }

    /** The connection to the storage failed or broke off, so the storage did not answer the request. */
    static final class ConnectionFailedException extends MinioException {
        ConnectionFailedException(@Nonnull IOException cause) {
            super(cause);
        }
    }
}
