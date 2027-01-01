package de.aivot.prosuna.backend.core.services;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Keeps an element that runs without a transaction from sending requests after its task has ended. Its scripts and
 * services send requests before the element itself does, and each of them can carry case data.
 *
 * <p>Every request goes through {@link #dispatch}. It locks the instance, checks that the task has not ended, hands the
 * request to its transport and only then releases the lock. Ending the task needs the same lock, so it either sees a
 * request that is already on its way or prevents it. The response is awaited without the lock.
 *
 * <p>A client therefore sends each request in three steps:
 * <ol>
 *     <li>Prepare everything that can take time, e.g. load a password, resolve the host or convert a file.</li>
 *     <li>Hand the prepared request to an asynchronous transport in {@link #dispatch}, e.g. with
 *     {@code HttpClient.sendAsync}. The transport must accept it without waiting, also not for a free place in a queue.</li>
 *     <li>Wait for the response.</li>
 * </ol>
 *
 * <p>A redirect, a repetition and a token request are requests of their own, so each of them needs its own dispatch. A
 * transport that repeats requests or follows redirects by itself must not do so. {@link GuardedHttpClient} for the HTTP
 * client of the JDK and {@link GuardedOkHttpInterceptor} for OkHttp follow these rules. {@link HttpService} and the
 * storage providers for WebDAV and S3 use them, and the mail and virus scanner services follow the rules as well, so
 * their callers do not have to do anything.
 *
 * <p>A blocking protocol cannot hand a whole request over. There, everything before the command that triggers the action
 * is preparation: connect, log in and, for an e-mail, name its recipients. Only the write of this command belongs in
 * {@link #dispatch}, for SMTP the write of {@code DATA}, and the rest of the exchange follows without the lock. Creating a
 * local file works the same way.
 *
 * <p>Requests outside such an element, e.g. of scripts in forms, are sent without a check.
 */
public final class ExternalRequestGuard {
    private static final Gate OPEN = new Gate(null, null);
    // The element is configured and prepared on a single thread, including its scripts and templates.
    private static final ThreadLocal<Gate> GATE = ThreadLocal.withInitial(() -> OPEN);
    // Another thread holds the lock for this one meanwhile, so a nested dispatch would wait for it forever.
    private static final ThreadLocal<Boolean> DISPATCHING = ThreadLocal.withInitial(() -> false);

    private ExternalRequestGuard() {
    }

    /** Checks every request on this thread with the starter until the returned scope is closed. Scopes must not be nested. */
    @Nonnull
    public static Scope startWith(@Nonnull Starter starter) {
        var scope = new Scope(starter);
        GATE.set(new Gate(scope, null));
        return scope;
    }

    /**
     * Hands a prepared request to its transport, unless the task of this thread's element has ended. Check and handoff
     * happen under the lock on the instance. The handoff runs on this thread and must not wait for anything.
     *
     * @return the result of the handoff, e.g. the future of the response
     * @throws RefusedException      if the task has ended, so the request was not sent
     * @throws IllegalStateException if this thread has a transaction, because it could hold the lock itself
     */
    public static <T, E extends Exception> T dispatch(@Nonnull Request<T, E> handoff) throws E {
        return gate().dispatch(handoff);
    }

    /** The gate of this thread's element, for clients that send their requests on threads of their own. */
    @Nonnull
    public static Gate gate() {
        return GATE.get();
    }

    /**
     * Prepares a call for a thread of its own, whose requests are checked like those of this thread. Once the task is done
     * or cancelled, all further requests of the call are refused. A client that ignores its interruption therefore cannot
     * repeat a request after the element has stopped waiting for it.
     */
    @Nonnull
    public static <T, E extends Exception> FutureTask<T> task(@Nonnull Request<T, E> call) {
        return new Call<>(call, null);
    }

    /**
     * Like {@link #task(Request)}, but cancels the task once the call has taken longer than the limit. That does not
     * depend on a thread that waits for the answer. Waiting for the check of a request does not count: it can take as long
     * as another action holds the lock on the instance, and nothing is sent meanwhile.
     */
    @Nonnull
    public static <T, E extends Exception> FutureTask<T> task(@Nonnull Request<T, E> call, @Nonnull Duration limit) {
        return new Call<>(call, limit);
    }

    /**
     * Sends a request without a check, because it only finishes or undoes one that was already sent, e.g. reads what an
     * upload has created or deletes the file of a discarded one. The end of the task must not prevent it.
     */
    public static <T, E extends Exception> T followUp(@Nonnull Request<T, E> request) throws E {
        var gate = gate();
        GATE.set(OPEN);
        try {
            return request.send();
        } finally {
            GATE.set(gate);
        }
    }

    /** Reports a refused request again, because scripts can hide the exception or turn it into another error. */
    public static void requireNoneRefused() {
        var scope = gate().scope;
        if (scope != null && scope.refused) throw new RefusedException();
    }

    @FunctionalInterface
    public interface Starter {
        /** Runs the given action under the lock on the instance. Returns false without running it if the task has ended. */
        boolean start(@Nonnull Runnable request);
    }

    @FunctionalInterface
    public interface Request<T, E extends Exception> {
        T send() throws E;
    }

    private static final class Call<T> extends FutureTask<T> {
        private final Gate creator = gate();
        private long remainingNanos;
        private long resumedAt;
        @Nullable
        private CompletableFuture<Void> timer;

        private Call(@Nonnull Request<T, ?> call, @Nullable Duration limit) {
            super(call::send);
            remainingNanos = limit == null ? Long.MAX_VALUE : limit.toNanos();
        }

        @Override
        public void run() {
            GATE.set(new Gate(creator.scope, this));
            resume();
            try {
                super.run();
            } finally {
                GATE.remove();
            }
        }

        @Override
        protected void done() {
            pause();
        }

        private boolean isAbandoned() {
            return isDone() || creator.isAbandoned();
        }

        private synchronized void resume() {
            if (remainingNanos == Long.MAX_VALUE || timer != null || isDone()) return;
            resumedAt = System.nanoTime();
            timer = new CompletableFuture<Void>().orTimeout(remainingNanos, TimeUnit.NANOSECONDS);
            timer.whenComplete((ignored, timeout) -> {
                if (timeout != null) cancel(true);
            });
        }

        private synchronized void pause() {
            if (timer == null) return;
            timer.complete(null);
            timer = null;
            remainingNanos -= System.nanoTime() - resumedAt;
        }
    }

    public static final class Gate {
        @Nullable
        private final Scope scope;
        @Nullable
        private final Call<?> call;

        private Gate(@Nullable Scope scope, @Nullable Call<?> call) {
            this.scope = scope;
            this.call = call;
        }

        /** Whether nothing is ever refused here, so a transport may repeat and redirect requests by itself. */
        public boolean isOpen() {
            return this == OPEN;
        }

        /** Does the same as {@link ExternalRequestGuard#dispatch}, but on any thread. */
        public <T, E extends Exception> T dispatch(@Nonnull Request<T, E> handoff) throws E {
            if (scope == null || DISPATCHING.get()) return handOver(handoff);
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("A request must not be sent within a transaction, which could hold the lock that the check needs");
            }
            // An ended task never runs again, so there is no need to ask a second time.
            if (scope.refused) throw new RefusedException();

            var allowed = new CompletableFuture<Boolean>();
            var handedOver = new CompletableFuture<Void>();
            // Another thread holds the lock, so its transaction is not left open on this one. It releases the lock only
            // after the handoff. Otherwise the task could end between the check and the request.
            Thread.ofVirtual().name("external-request-lock").start(() -> {
                try {
                    allowed.complete(scope.starter.start(() -> {
                        allowed.complete(true);
                        handedOver.join();
                    }));
                } catch (Throwable failure) {
                    allowed.completeExceptionally(failure);
                }
            });
            try {
                if (!isAllowed(allowed)) {
                    scope.refused = true;
                    throw new RefusedException();
                }
                DISPATCHING.set(true);
                return handOver(handoff);
            } finally {
                DISPATCHING.remove();
                handedOver.complete(null);
            }
        }

        private <T, E extends Exception> T handOver(@Nonnull Request<T, E> handoff) throws E {
            if (isAbandoned()) throw new RefusedException();
            return handoff.send();
        }

        private boolean isAbandoned() {
            return call != null && call.isAbandoned();
        }

        private boolean isAllowed(@Nonnull CompletableFuture<Boolean> allowed) {
            if (call != null) call.pause();
            try {
                return allowed.join();
            } catch (CompletionException exception) {
                if (exception.getCause() instanceof RuntimeException failure) throw failure;
                throw exception;
            } finally {
                if (call != null) call.resume();
            }
        }
    }

    public static final class Scope implements AutoCloseable {
        private final Starter starter;
        private volatile boolean refused;

        private Scope(@Nonnull Starter starter) {
            this.starter = starter;
        }

        @Override
        public void close() {
            GATE.remove();
        }
    }

    public static final class RefusedException extends IllegalStateException {
        public static final String MESSAGE = "Die Aufgabe wurde beendet, bevor die externe Anfrage gesendet wurde.";

        private RefusedException() {
            super(MESSAGE);
        }
    }
}
