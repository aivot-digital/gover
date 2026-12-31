package de.aivot.prosuna.backend.core.services;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;

/**
 * Keeps an element that runs without a transaction from sending requests after its task has ended. Its scripts and
 * services send requests before the element itself does, and each of them can carry case data.
 *
 * <p>A client can prepare a request for a while, e.g. load a password or wait for a free thread. It therefore passes a
 * gate directly before it hands the request to its transport: {@link #beforeDispatch}. The gate locks the instance,
 * checks that the task has not ended and keeps the lock until the sending thread runs again. Between the gate and the
 * transport, a client must not wait for anything. The response is awaited without the lock.
 *
 * <p>A client that sends several requests, e.g. for a token first, or that repeats a failed one passes the gate before
 * each of them. A redirect that the HTTP client of the JDK follows on its own still belongs to the first request. The
 * same applies to a GET request that this client repeats because the server closed a kept connection.
 *
 * <p>{@link HttpService} and the storage providers pass the gate themselves. Requests outside such an element, e.g. of
 * scripts in forms, pass it without a check.
 */
public final class ExternalRequestGuard {
    private static final Gate OPEN = new Gate(null, () -> false);
    private static final Gate CHECKED = new Gate(null, () -> false);
    // The element is configured and prepared on a single thread, including its scripts and templates.
    private static final ThreadLocal<Gate> GATE = ThreadLocal.withInitial(() -> OPEN);

    private ExternalRequestGuard() {
    }

    /** Checks every request on this thread with the starter until the returned scope is closed. Scopes must not be nested. */
    @Nonnull
    public static Scope startWith(@Nonnull Starter starter) {
        var scope = new Scope(starter);
        GATE.set(new Gate(scope, () -> false));
        return scope;
    }

    /**
     * Passes the gate and sends a request. Every service that an element can use while it is configured or prepares its
     * request must send its own requests through this method, because it cannot rely on its client to pass the gate. A
     * client that prepares the request itself or sends more than one also calls {@link #beforeDispatch}.
     *
     * @throws RefusedException if the task has ended, so the request was not sent
     */
    public static <T, E extends Exception> T send(@Nonnull Request<T, E> request) throws E {
        beforeDispatch();
        return request.send();
    }

    /**
     * Waits until the task of this thread's element is checked. Clients call this directly before each request, after
     * everything that can take time. The calling thread must not hold the lock on the instance.
     *
     * @throws RefusedException if the task has ended, so the request must not be sent
     */
    public static void beforeDispatch() {
        gate().pass();
    }

    /** The gate of this thread's element, for clients that send their requests on threads of their own. */
    @Nonnull
    public static Gate gate() {
        return GATE.get();
    }

    /**
     * Prepares a call for a thread of its own, on which its requests pass the gate of this thread's element as well.
     * Once the task is done or cancelled, the gate refuses all further requests of the call. A client that ignores its
     * interruption therefore cannot repeat a request after the element has stopped waiting for it.
     *
     * <p>Create the task before {@code ProcessNodeExecutionInitContext.startExternalCall} and only start its thread there.
     */
    @Nonnull
    public static <T, E extends Exception> FutureTask<T> task(@Nonnull Request<T, E> call) {
        var gate = gate();
        if (gate == CHECKED) throw new IllegalStateException("The task must be created before the call that starts it");
        return new FutureTask<>(() -> send(call)) {
            @Override
            public void run() {
                GATE.set(new Gate(gate.scope, () -> isDone() || gate.abandoned.getAsBoolean()));
                try {
                    super.run();
                } finally {
                    GATE.remove();
                }
            }
        };
    }

    /** Runs a request that was checked under the lock this thread still holds. The gate would wait for that lock forever. */
    public static void withoutGate(@Nonnull Runnable request) {
        var gate = gate();
        GATE.set(CHECKED);
        try {
            request.run();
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

    public static final class Gate {
        @Nullable
        private final Scope scope;
        private final BooleanSupplier abandoned;

        private Gate(@Nullable Scope scope, @Nonnull BooleanSupplier abandoned) {
            this.scope = scope;
            this.abandoned = abandoned;
        }

        /** Does the same as {@link #beforeDispatch}, but on any thread. */
        public void pass() {
            if (scope != null) {
                // An ended task never runs again, so there is no need to ask a second time.
                if (!scope.refused && !check(scope.starter)) scope.refused = true;
                if (scope.refused) throw new RefusedException();
            }
            if (abandoned.getAsBoolean()) throw new RefusedException();
        }

        private static boolean check(@Nonnull Starter starter) {
            var allowed = new CompletableFuture<Boolean>();
            var passed = new CompletableFuture<Void>();
            // The sending thread waits for the response later, so another one holds the lock. It releases the lock only
            // once the sending thread runs again. Otherwise the task could end while that thread waits for a processor.
            Thread.ofVirtual().name("external-request-gate").start(() -> {
                try {
                    allowed.complete(starter.start(() -> {
                        allowed.complete(true);
                        passed.join();
                    }));
                } catch (Throwable failure) {
                    allowed.completeExceptionally(failure);
                }
            });
            try {
                return allowed.join();
            } catch (CompletionException exception) {
                if (exception.getCause() instanceof RuntimeException failure) throw failure;
                throw exception;
            } finally {
                passed.complete(null);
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
