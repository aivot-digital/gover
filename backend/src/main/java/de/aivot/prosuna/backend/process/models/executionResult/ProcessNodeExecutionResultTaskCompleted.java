package de.aivot.prosuna.backend.process.models.executionResult;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

public class ProcessNodeExecutionResultTaskCompleted extends ProcessNodeExecutionResult {
    @Nonnull
    private String viaPort;

    /** File number to add to the instance on completion. The instance keeps each file number only once. */
    @Nullable
    private String assignedFileNumber;

    // region constructor

    public ProcessNodeExecutionResultTaskCompleted() {
        this.viaPort = "default";
    }

    public ProcessNodeExecutionResultTaskCompleted(@Nonnull String viaPort) {
        this.viaPort = viaPort;
    }

    // endregion

    // region factory methods

    public static ProcessNodeExecutionResultTaskCompleted of(@Nonnull String viaPort) {
        return new ProcessNodeExecutionResultTaskCompleted(viaPort);
    }

    // endregion

    @Nonnull
    public String getViaPort() {
        return viaPort;
    }

    public ProcessNodeExecutionResultTaskCompleted setViaPort(@Nonnull String viaPort) {
        this.viaPort = viaPort;
        return this;
    }

    @Nullable
    public String getAssignedFileNumber() {
        return assignedFileNumber;
    }

    public ProcessNodeExecutionResultTaskCompleted setAssignedFileNumber(@Nullable String assignedFileNumber) {
        this.assignedFileNumber = assignedFileNumber;
        return this;
    }
}
