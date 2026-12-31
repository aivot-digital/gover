package de.aivot.prosuna.backend.process.models.executionResult;

import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

public class ProcessNodeExecutionResultTaskAssigned extends ProcessNodeExecutionResult {
    @Nonnull
    private String assignedUserId;
    @Nullable
    private AssigneeSelection assigneeSelection;

    // region constructor

    public ProcessNodeExecutionResultTaskAssigned() {
        this.assignedUserId = "";
    }

    public ProcessNodeExecutionResultTaskAssigned(@Nonnull String userId) {
        this.assignedUserId = userId;
    }

    // endregion

    // region factory methods

    public static ProcessNodeExecutionResultTaskAssigned of(@Nonnull String userId) {
        return new ProcessNodeExecutionResultTaskAssigned(userId);
    }

    public static ProcessNodeExecutionResultTaskAssigned of(@Nonnull UserEntity user) {
        return new ProcessNodeExecutionResultTaskAssigned(user.getId());
    }

    /**
     * Selects the person only when the assignment is stored under the lock on the instance. Elements that run outside a
     * transaction need this if the selection depends on the instance, because staff can reassign it meanwhile.
     */
    public static ProcessNodeExecutionResultTaskAssigned of(@Nonnull AssigneeSelection selection) {
        var result = new ProcessNodeExecutionResultTaskAssigned();
        result.assigneeSelection = selection;
        return result;
    }

    // endregion

    @Nonnull
    public String getAssignedUserId() {
        return assignedUserId;
    }

    /** Applies a selection that was postponed until now. It is repeated whenever storing the result is repeated. */
    public void selectAssignee(@Nonnull ProcessInstanceEntity currentInstance) throws ProcessNodeExecutionException {
        if (assigneeSelection != null) assignedUserId = assigneeSelection.select(currentInstance);
    }

    @FunctionalInterface
    public interface AssigneeSelection {
        @Nonnull
        String select(@Nonnull ProcessInstanceEntity currentInstance) throws ProcessNodeExecutionException;
    }

    public ProcessNodeExecutionResultTaskAssigned setAssignedUserId(@Nonnull String assignedUserId) {
        this.assignedUserId = assignedUserId;
        return this;
    }
}
