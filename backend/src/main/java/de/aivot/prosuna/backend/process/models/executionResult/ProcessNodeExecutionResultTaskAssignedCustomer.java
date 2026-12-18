package de.aivot.prosuna.backend.process.models.executionResult;

import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.process.models.ProcessNodeCustomerReceipt;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Objects;

public class ProcessNodeExecutionResultTaskAssignedCustomer extends ProcessNodeExecutionResult {
    @Nullable
    private String identityId;
    @Nullable
    private final String taskLinkLabel;
    @Nullable
    private final ProcessNodeCustomerReceipt handoffReceipt;

    // region constructor

    public ProcessNodeExecutionResultTaskAssignedCustomer() {
        this(null, null, null);
    }

    public ProcessNodeExecutionResultTaskAssignedCustomer(@Nonnull String identityId) {
        this(identityId, null, null);
    }

    private ProcessNodeExecutionResultTaskAssignedCustomer(@Nullable String identityId, @Nullable String taskLinkLabel,
                                                            @Nullable ProcessNodeCustomerReceipt handoffReceipt) {
        this.identityId = identityId;
        this.taskLinkLabel = taskLinkLabel;
        this.handoffReceipt = handoffReceipt;
    }

    // endregion

    // region factory methods

    public static ProcessNodeExecutionResultTaskAssignedCustomer of(@Nonnull String identityId) {
        return new ProcessNodeExecutionResultTaskAssignedCustomer(identityId);
    }

    public static ProcessNodeExecutionResultTaskAssignedCustomer of(@Nonnull IdentityData identityData) {
        return new ProcessNodeExecutionResultTaskAssignedCustomer(identityData.identityId());
    }

    public static ProcessNodeExecutionResultTaskAssignedCustomer withoutIdentity() {
        return new ProcessNodeExecutionResultTaskAssignedCustomer();
    }

    // endregion


    @Nullable
    public String getIdentityId() {
        return identityId;
    }

    public ProcessNodeExecutionResultTaskAssignedCustomer setIdentityId(@Nonnull String identityId) {
        this.identityId = identityId;
        return this;
    }

    /** Assigns the task and includes its public link in the message to the assignee. */
    @Nonnull
    public static ProcessNodeExecutionResultTaskAssignedCustomer invite(@Nonnull String identityId, @Nonnull CommunicationMessage message,
                                                                      @Nonnull String taskLinkLabel) {
        return invitation(identityId, message, taskLinkLabel, null);
    }

    /** Transfers an active customer task to another identity. The runtime replaces the previous recipient's link. */
    @Nonnull
    public static ProcessNodeExecutionResultTaskAssignedCustomer handOffTo(@Nonnull String identityId, @Nonnull CommunicationMessage message,
                                                                          @Nonnull String taskLinkLabel, @Nonnull ProcessNodeCustomerReceipt receipt) {
        return invitation(identityId, message, taskLinkLabel, Objects.requireNonNull(receipt));
    }

    @Nonnull
    private static ProcessNodeExecutionResultTaskAssignedCustomer invitation(@Nonnull String identityId, @Nonnull CommunicationMessage message,
                                                                            @Nonnull String taskLinkLabel, @Nullable ProcessNodeCustomerReceipt handoffReceipt) {
        var linkLabel = StringUtils.toNullableTrimmedString(taskLinkLabel);
        if (linkLabel == null) {
            throw new IllegalArgumentException("Der Aufgabenlink benötigt eine Beschriftung.");
        }
        var request = new ProcessNodeExecutionResultCommunicationRequest(identityId, message);
        var result = new ProcessNodeExecutionResultTaskAssignedCustomer(request.recipientIdentityId(), linkLabel, handoffReceipt);
        result.setCommunicationRequest(request);
        return result;
    }

    public boolean isHandoff() {
        return handoffReceipt != null;
    }

    @Nullable
    public ProcessNodeCustomerReceipt getHandoffReceipt() {
        return handoffReceipt;
    }

    @Nullable
    public String getTaskLinkLabel() {
        return taskLinkLabel;
    }
}
