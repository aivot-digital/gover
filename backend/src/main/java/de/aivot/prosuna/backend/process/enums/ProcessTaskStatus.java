package de.aivot.prosuna.backend.process.enums;

/**
 * Task status values persisted in {@code process_instance_tasks.status}.
 * They preserve the ordinal values used before explicit conversion was introduced, so declaration and database order
 * intentionally differ.
 * Existing database values must not be changed or reused; new statuses need a new value.
 */
public enum ProcessTaskStatus {
    Running(0),
    Paused(1),
    AwaitingPayment(6),
    AwaitingCustomer(7),
    Completed(2),
    Aborted(3),
    Failed(4),
    Restarted(5),
    InProgress(8),
    AwaitingStaff(9),
    DeadlineExceeded(10),
    /** The element runs outside a transaction, so the task is visible although nobody can act on it yet. */
    Executing(11),
    ;

    private final short databaseValue;

    ProcessTaskStatus(int databaseValue) {
        if (databaseValue < Short.MIN_VALUE || databaseValue > Short.MAX_VALUE) {
            throw new IllegalArgumentException("Process task status database value must fit into a smallint");
        }
        this.databaseValue = (short) databaseValue;
    }

    public short getDatabaseValue() {
        return databaseValue;
    }

    public boolean isTerminal() {
        return this == Completed || this == Aborted || this == Failed || this == Restarted || this == DeadlineExceeded;
    }
}
