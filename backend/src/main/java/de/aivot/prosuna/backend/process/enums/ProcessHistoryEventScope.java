package de.aivot.prosuna.backend.process.enums;

public enum ProcessHistoryEventScope {
    Task,
    ManualInterventions,
    PaymentWarnings,
    InstanceErrors,
    /** Notices on an unknown or discarded outcome that no task shows, because its restart has not created a replacement. */
    ExecutionNotices
}
