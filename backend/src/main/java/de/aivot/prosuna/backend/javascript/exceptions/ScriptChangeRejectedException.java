package de.aivot.prosuna.backend.javascript.exceptions;

import jakarta.annotation.Nonnull;
import org.graalvm.polyglot.PolyglotException;
import org.springframework.core.NestedExceptionUtils;

/**
 * A script tried to change data while an element runs without a transaction. Unlike other script errors, the message
 * contains neither process data nor internals, so the process history can show it.
 */
public class ScriptChangeRejectedException extends IllegalStateException {
    public static final String MESSAGE = "Low-Code-Skripte in der Konfiguration dieses Prozesselements können Daten nur lesen. "
            + "Führen Sie Änderungen an Anlagensätzen und Datenobjekten sowie HTTP-POST-Anfragen außerhalb dieser Konfiguration aus, "
            + "zum Beispiel in einem anderen Prozesselement.";

    public ScriptChangeRejectedException() {
        super(MESSAGE);
    }

    /** The JavaScript engine hides exceptions of function providers from the ordinary cause chain. */
    public static boolean isCauseOf(@Nonnull Exception exception) {
        return NestedExceptionUtils.getMostSpecificCause(exception) instanceof PolyglotException polyglotException
                && polyglotException.isHostException()
                && polyglotException.asHostException() instanceof ScriptChangeRejectedException;
    }
}
