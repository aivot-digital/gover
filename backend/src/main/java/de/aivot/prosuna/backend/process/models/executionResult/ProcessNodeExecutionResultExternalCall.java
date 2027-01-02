package de.aivot.prosuna.backend.process.models.executionResult;

import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import jakarta.annotation.Nonnull;

/**
 * Returned by a staff event that has to wait for an external service. The event only validates and prepares the call.
 * The platform stores the data of this result, so it must contain the inputs of the staff member. After the commit, it
 * runs the call in the same request, but without a transaction or the lock on the process instance, and stores the final
 * result in a second transaction. If the call fails, the task returns to the staff member with the data of this result.
 * If the backend stops during the call or every attempt to store the outcome ends in an unexpected error, e.g. of the
 * database, the task fails and all its attachments are deleted.
 *
 * <p>The call must follow the rules of {@link ProcessNodeDefinition#runsOutsideTransaction()}. The staff member waits
 * for it, so its limits must stay well below the five minutes after which an execution counts as interrupted.
 */
public class ProcessNodeExecutionResultExternalCall extends ProcessNodeExecutionResult {
    private final Call call;

    public ProcessNodeExecutionResultExternalCall(@Nonnull Call call) {
        this.call = call;
    }

    @Nonnull
    public Call getCall() {
        return call;
    }

    @FunctionalInterface
    public interface Call {
        @Nonnull
        ProcessNodeExecutionResult run(@Nonnull ProcessNodeExecutionInitContext<?> context) throws ProcessNodeExecutionException;
    }
}
