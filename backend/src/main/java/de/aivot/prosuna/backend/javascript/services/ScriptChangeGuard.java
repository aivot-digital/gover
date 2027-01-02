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

    /** Rejects changes by scripts on this thread until the returned scope is closed. A scope within another changes nothing. */
    @Nonnull
    public static Scope readOnly() {
        if (READ_ONLY.get() != null) return () -> {};
        READ_ONLY.set(true);
        return READ_ONLY::remove;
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
