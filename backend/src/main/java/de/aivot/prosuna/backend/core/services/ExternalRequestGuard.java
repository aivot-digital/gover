package de.aivot.prosuna.backend.core.services;

import jakarta.annotation.Nonnull;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * Keeps an element that runs without a transaction from sending requests after its task has ended. Its scripts and
 * services send requests before the element itself does, and each of them can carry case data.
 *
 * <p>Requests outside such an element, e.g. of scripts in forms, are sent directly.
 */
public final class ExternalRequestGuard {
    // The element is configured and prepared on a single thread, including its scripts and templates.
    private static final ThreadLocal<Scope> SCOPE = new ThreadLocal<>();

    private ExternalRequestGuard() {
    }

    /** Passes every request on this thread to the starter until the returned scope is closed. Scopes must not be nested. */
    @Nonnull
    public static Scope startWith(@Nonnull Starter starter) {
        var scope = new Scope(starter);
        SCOPE.set(scope);
        return scope;
    }

    /**
     * Sends a request and waits for its response. Every service that an element can use while it is configured or
     * prepares its request must send its own requests through this method. The element itself sends its request with
     * {@code ProcessNodeExecutionInitContext.runExternalCall}, which also records it and limits the wait.
     *
     * @throws RefusedException if the task has ended, so the request was not sent
     */
    public static <T, E extends Exception> T send(@Nonnull Request<T, E> request) throws E {
        var scope = SCOPE.get();
        if (scope == null) return request.send();

        // The clients block until the response arrives, so a thread of its own lets the starter only start the request.
        var response = new FutureTask<T>(request::send);
        var thread = Thread.ofVirtual().name("external-request").unstarted(response);
        // An ended task never runs again, so there is no need to ask a second time.
        if (scope.refused || !scope.starter.start(thread::start)) {
            scope.refused = true;
            throw new RefusedException();
        }

        var interrupted = false;
        try {
            while (true) {
                try {
                    return response.get();
                } catch (InterruptedException exception) {
                    // The request ends in the same way as if this thread had sent it.
                    interrupted = true;
                    thread.interrupt();
                }
            }
        } catch (ExecutionException exception) {
            throw ExternalRequestGuard.<E>failureOf(exception);
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    /** Returns the exception that the request itself threw, because callers handle the exceptions of their client. */
    @Nonnull
    @SuppressWarnings("unchecked") // The request throws nothing else.
    public static <E extends Exception> E failureOf(@Nonnull ExecutionException exception) {
        if (exception.getCause() instanceof Error error) throw error;
        return (E) exception.getCause();
    }

    /** Reports a refused request again, because scripts can hide the exception or turn it into another error. */
    public static void requireNoneRefused() {
        var scope = SCOPE.get();
        if (scope != null && scope.refused) throw new RefusedException();
    }

    @FunctionalInterface
    public interface Starter {
        /** Starts the request without waiting for its response. Returns false without starting it if the task has ended. */
        boolean start(@Nonnull Runnable request);
    }

    @FunctionalInterface
    public interface Request<T, E extends Exception> {
        T send() throws E;
    }

    public static final class Scope implements AutoCloseable {
        private final Starter starter;
        private boolean refused;

        private Scope(@Nonnull Starter starter) {
            this.starter = starter;
        }

        @Override
        public void close() {
            SCOPE.remove();
        }
    }

    public static final class RefusedException extends IllegalStateException {
        public static final String MESSAGE = "Die Aufgabe wurde beendet, bevor die externe Anfrage gesendet wurde.";

        private RefusedException() {
            super(MESSAGE);
        }
    }
}
