package de.aivot.prosuna.backend.process.enums;

/**
 * Steps that an element running outside a transaction can report to staff. The app shows a fixed label for each, so
 * nothing from the request or its attachments can appear in the progress.
 */
public enum ProcessTaskExecutionStep {
    PreparingAttachments,
    WaitingForPaymentProvider,
    WaitingForAiProvider,
    WaitingForResponse,
    ProcessingResponse,
    CreatingDocument,
    SendingEmail,
    StoringAttachments;

    /** Holds the current step in the runtime data of an executing task. */
    public static final String RUNTIME_KEY = "executionStep";
}
