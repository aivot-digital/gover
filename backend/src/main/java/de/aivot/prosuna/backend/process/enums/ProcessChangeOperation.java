package de.aivot.prosuna.backend.process.enums;

/**
 * The row operation an entry of the change history records. {@link #BASELINE} marks the state recorded when the change
 * history was introduced.
 */
public enum ProcessChangeOperation {
    INSERT,
    UPDATE,
    DELETE,
    BASELINE,
}
