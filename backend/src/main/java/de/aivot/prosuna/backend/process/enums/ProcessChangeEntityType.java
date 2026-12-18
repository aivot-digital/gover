package de.aivot.prosuna.backend.process.enums;

/**
 * The process model table an entry of the change history belongs to. The values are written by the database trigger
 * {@code fun_record_process_change}.
 */
public enum ProcessChangeEntityType {
    PROCESS,
    VERSION,
    NODE,
    EDGE,
    TEST_CONFIG,
}
