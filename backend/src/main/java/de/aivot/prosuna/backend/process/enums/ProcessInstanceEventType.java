package de.aivot.prosuna.backend.process.enums;

/** Stable identifiers for process state changes and notices in the instance history. */
public enum ProcessInstanceEventType {
    InstanceLocked,
    InstanceUnlocked,
    InstanceTerminated,
    PaymentReviewRequired,
    ExecutionFailedWhileLocked
}
