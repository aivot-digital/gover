package de.aivot.prosuna.backend.javascript.services;

import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import jakarta.annotation.Nonnull;

/**
 * Lets scripts only read data while the current thread evaluates an element without a transaction. Their changes would
 * be committed at once, so they would remain if the element fails and happen again in its next attempt.
 */
public final class ScriptChangeGuard {
    // A script runs on the thread that evaluates the element, including scripts within templates and nested engines.
    private static final ThreadLocal<Boolean> READ_ONLY = new ThreadLocal<>();

    private ScriptChangeGuard() {
    }

    /** Rejects changes by scripts on this thread until the returned scope is closed. These scopes must not be nested in each other. */
    @Nonnull
    public static Scope readOnly() {
        READ_ONLY.set(true);
        return READ_ONLY::remove;
    }

    /**
     * Lifts the restriction until the returned scope is closed. Only for the scripts of a submitted form: they have
     * already run with all their changes while it was filled in, and a rejected one would silently lose its value.
     */
    @Nonnull
    public static Scope allowChanges() {
        var readOnly = READ_ONLY.get();
        READ_ONLY.remove();
        return () -> READ_ONLY.set(readOnly);
    }

    /** Must be called first by every function for scripts that changes data in Prosuna or in another system. */
    public static void requireChangesAllowed() {
        if (READ_ONLY.get() != null) throw new ScriptChangeRejectedException();
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
