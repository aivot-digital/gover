package de.aivot.prosuna.backend.javascript.services;

import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Lets scripts only read data while the current thread evaluates an element without a transaction. Their changes would
 * be committed at once, so they would remain if the element fails and happen again in its next attempt.
 */
public final class ScriptChangeGuard {
    // A script runs on the thread that evaluates the element, including scripts within templates and nested engines.
    private static final ThreadLocal<Restriction> RESTRICTION = new ThreadLocal<>();

    private ScriptChangeGuard() {
    }

    /** Like {@link #readOnly(Attempt)} for scripts that do not belong to an attempt whose task can end meanwhile. */
    @Nonnull
    public static Scope readOnly() {
        return readOnly(change -> {
            change.run();
            return true;
        });
    }

    /**
     * Rejects changes by scripts on this thread until the returned scope is closed. The attempt decides about the changes
     * that {@link #allowChanges} permits in between. A scope within another keeps the attempt of the outer one.
     */
    @Nonnull
    public static Scope readOnly(@Nonnull Attempt attempt) {
        var outer = RESTRICTION.get();
        if (outer == null) {
            RESTRICTION.set(new Restriction(attempt, false));
            return RESTRICTION::remove;
        }
        RESTRICTION.set(new Restriction(outer.attempt(), false));
        return () -> RESTRICTION.set(outer);
    }

    /**
     * Lifts the restriction until the returned scope is closed. Only for the scripts of a submitted form: they have
     * already run with all their changes while it was filled in, and a rejected one would silently lose its value. Once
     * the task of the attempt has ended, their changes are refused nevertheless.
     */
    @Nonnull
    public static Scope allowChanges() {
        var restriction = RESTRICTION.get();
        if (restriction == null) return () -> {};
        RESTRICTION.set(new Restriction(restriction.attempt(), true));
        return () -> RESTRICTION.set(restriction);
    }

    /** Must be called first by every function for scripts that changes data in Prosuna or in another system. */
    public static void requireChangesAllowed() {
        var restriction = RESTRICTION.get();
        if (restriction != null && !restriction.changesAllowed()) throw new ScriptChangeRejectedException();
    }

    /**
     * Changes data in Prosuna for a script. Every function for scripts must save its changes this way: without a
     * transaction, the task can end between the start of the script and the change.
     */
    @Nullable
    public static <T, E extends Exception> T change(@Nonnull Change<T, E> change) throws E {
        requireChangesAllowed();
        var restriction = RESTRICTION.get();
        if (restriction == null) return change.run();

        var result = new AtomicReference<T>();
        try {
            // Leaves the attempt with an exception, so it rolls back a change that failed.
            var saved = restriction.attempt().runUnlessEnded(() -> {
                try {
                    result.set(change.run());
                } catch (RuntimeException exception) {
                    throw exception;
                } catch (Exception exception) {
                    throw new CheckedFailure(exception);
                }
            });
            if (!saved) throw new IllegalStateException("Die Aufgabe wurde beendet, bevor das Skript die Änderung gespeichert hat.");
        } catch (CheckedFailure failure) {
            @SuppressWarnings("unchecked") // The change throws no other checked exception.
            var cause = (E) failure.getCause();
            throw cause;
        }
        return result.get();
    }

    @FunctionalInterface
    public interface Attempt {
        /** Runs the change so that the task cannot end before it is committed. Returns false without running it if the task has ended. */
        boolean runUnlessEnded(@Nonnull Runnable change);
    }

    @FunctionalInterface
    public interface Change<T, E extends Exception> {
        T run() throws E;
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    private record Restriction(@Nonnull Attempt attempt, boolean changesAllowed) {
    }

    private static final class CheckedFailure extends CompletionException {
        private CheckedFailure(@Nonnull Exception cause) {
            super(cause);
        }
    }
}
