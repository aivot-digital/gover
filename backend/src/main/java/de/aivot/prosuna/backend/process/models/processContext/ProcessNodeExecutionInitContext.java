package de.aivot.prosuna.backend.process.models.processContext;

import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public class ProcessNodeExecutionInitContext<NodeConfig> extends ProcessNodeExecutionContextBase {
    /**
     * The process data available during the execution of the node.
     */
    @Nonnull
    private final ProcessExecutionData currentProcessExecutionData;

    /**
     * The configuration data available during the execution of the node.
     */
    @Nonnull
    private final NodeConfig configurationOfExecutingNode;

    /**
     * Effective configuration values behind the typed node configuration. Nodes normally use the POJO, but fields
     * added to a layout dynamically cannot always be represented by that static type.
     */
    @Nonnull
    private final EffectiveElementValues effectiveConfigurationValuesOfExecutingNode;

    @Nonnull
    private final ExternalCallStarter externalCallStarter;

    @Nonnull
    private final StepReporter stepReporter;

    public ProcessNodeExecutionInitContext(@Nonnull ProcessNodeExecutionLogger logger,
                                           @Nonnull ProcessNodeEntity thisNode,
                                           @Nonnull ProcessInstanceEntity thisProcessInstance,
                                           @Nonnull ProcessInstanceTaskEntity thisTask,
                                           @Nullable ProcessTestClaimEntity testClaim,
                                           @Nonnull ProcessExecutionData currentProcessExecutionData,
                                           @Nonnull NodeConfig configurationOfExecutingNode) {
        this(
                logger,
                thisNode,
                thisProcessInstance,
                thisTask,
                testClaim,
                currentProcessExecutionData,
                configurationOfExecutingNode,
                new EffectiveElementValues()
        );
    }

    public ProcessNodeExecutionInitContext(@Nonnull ProcessNodeExecutionLogger logger,
                                           @Nonnull ProcessNodeEntity thisNode,
                                           @Nonnull ProcessInstanceEntity thisProcessInstance,
                                           @Nonnull ProcessInstanceTaskEntity thisTask,
                                           @Nullable ProcessTestClaimEntity testClaim,
                                           @Nonnull ProcessExecutionData currentProcessExecutionData,
                                           @Nonnull NodeConfig configurationOfExecutingNode,
                                           @Nonnull EffectiveElementValues effectiveConfigurationValuesOfExecutingNode) {
        this(
                logger,
                thisNode,
                thisProcessInstance,
                thisTask,
                testClaim,
                currentProcessExecutionData,
                configurationOfExecutingNode,
                effectiveConfigurationValuesOfExecutingNode,
                (nodeData, call) -> call.run(),
                (step, current, total) -> {}
        );
    }

    public ProcessNodeExecutionInitContext(@Nonnull ProcessNodeExecutionLogger logger,
                                           @Nonnull ProcessNodeEntity thisNode,
                                           @Nonnull ProcessInstanceEntity thisProcessInstance,
                                           @Nonnull ProcessInstanceTaskEntity thisTask,
                                           @Nullable ProcessTestClaimEntity testClaim,
                                           @Nonnull ProcessExecutionData currentProcessExecutionData,
                                           @Nonnull NodeConfig configurationOfExecutingNode,
                                           @Nonnull EffectiveElementValues effectiveConfigurationValuesOfExecutingNode,
                                           @Nonnull ExternalCallStarter externalCallStarter,
                                           @Nonnull StepReporter stepReporter) {
        super(logger, thisNode, thisProcessInstance, thisTask, testClaim);
        this.currentProcessExecutionData = currentProcessExecutionData;
        this.configurationOfExecutingNode = configurationOfExecutingNode;
        this.effectiveConfigurationValuesOfExecutingNode = effectiveConfigurationValuesOfExecutingNode;
        this.externalCallStarter = externalCallStarter;
        this.stepReporter = stepReporter;
    }

    @Nonnull
    public ProcessExecutionData getCurrentProcessExecutionData() {
        return currentProcessExecutionData;
    }

    @Nonnull
    public NodeConfig getConfigurationOfExecutingNode() {
        return configurationOfExecutingNode;
    }

    @Nonnull
    public EffectiveElementValues getEffectiveConfigurationValuesOfExecutingNode() {
        return effectiveConfigurationValuesOfExecutingNode;
    }

    /**
     * Starts an external call of an element that runs outside a transaction. The element data is stored first, so the
     * request stays traceable if the call fails or its outcome is lost. The result replaces this data. The call then
     * starts under the instance lock, and only if the task has not ended meanwhile. Nothing is sent once staff have
     * terminated the instance.
     *
     * <p>Every call and every repetition of it must go through this method. Prepare the client and the request first. The
     * call must only hand the request to its transport, e.g. with {@code HttpClient.sendAsync}, and leave waiting for the
     * answer to the element. The rules for the transport are described at {@link ExternalRequestGuard}. A client that
     * follows them itself but blocks until the answer arrives needs a thread of its own, which the call starts with an
     * {@link ExternalRequestGuard#task}. Requests that only prepare the call, e.g. to convert an attachment, go through
     * {@link ExternalRequestGuard#dispatch} or a client that uses it. This stores no element data.
     *
     * <p>Elements that run within the transaction cannot store anything early, so this only starts the call for them.
     */
    @Nonnull
    public <T> T startExternalCall(@Nonnull Map<String, Object> nodeData, @Nonnull Supplier<T> call) throws ProcessNodeExecutionException {
        var started = new AtomicReference<T>();
        externalCallStarter.start(nodeData, () -> started.set(call.get()));
        return Objects.requireNonNull(started.get());
    }

    /**
     * Shows staff what an element that runs outside a transaction is currently doing. Reporting is optional and never
     * affects the execution. Reports of an attempt that has ended are ignored.
     *
     * <p>Elements that run within the transaction cannot show anything early, so this does nothing for them.
     */
    public void reportStep(@Nonnull ProcessTaskExecutionStep step) {
        stepReporter.report(step, null, null);
    }

    /** Reports a step that handles several items, e.g. the third of seven attachments. */
    public void reportStep(@Nonnull ProcessTaskExecutionStep step, int current, int total) {
        stepReporter.report(step, current, total);
    }

    @FunctionalInterface
    public interface StepReporter {
        void report(@Nonnull ProcessTaskExecutionStep step, @Nullable Integer current, @Nullable Integer total);
    }

    @FunctionalInterface
    public interface ExternalCallStarter {
        void start(@Nonnull Map<String, Object> nodeData, @Nonnull Runnable call) throws ProcessNodeExecutionException;
    }
}
