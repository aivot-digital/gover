package de.aivot.prosuna.backend.process.enums;

/** Only predefined steps may cross the transaction boundary. Never expose inputs or interim results. */
public enum ProcessTaskExecutionStep {
    PreparingAttachments,
    AwaitingResponse,
    ProcessingResponse
}
