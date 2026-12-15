package de.aivot.prosuna.backend.process.enums;

/**
 * Who caused an entry of the change history. {@link #UNATTRIBUTED} means the change ran outside a request of an
 * authenticated staff member, or bypassed the application's transaction hook.
 */
public enum ProcessChangeActorType {
    USER,
    SYSTEM,
    UNATTRIBUTED,
}
