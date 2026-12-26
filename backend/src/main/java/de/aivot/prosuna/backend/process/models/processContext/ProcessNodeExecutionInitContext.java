package de.aivot.prosuna.backend.process.models.processContext;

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
    private final NodeDataRecorder nodeDataRecorder;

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
                nodeData -> {},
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
                                           @Nonnull NodeDataRecorder nodeDataRecorder,
                                           @Nonnull StepReporter stepReporter) {
        super(logger, thisNode, thisProcessInstance, thisTask, testClaim);
        this.currentProcessExecutionData = currentProcessExecutionData;
        this.configurationOfExecutingNode = configurationOfExecutingNode;
        this.effectiveConfigurationValuesOfExecutingNode = effectiveConfigurationValuesOfExecutingNode;
        this.nodeDataRecorder = nodeDataRecorder;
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
     * Stores element data right before an external call of an element that runs outside a transaction, so the request
     * stays traceable if the call fails or its outcome is lost. The result replaces this data. Fails if the task has
     * ended meanwhile, e.g. because staff terminated the instance, so the call is not made in vain.
     *
     * <p>Elements that run within the transaction cannot store anything early, so this does nothing for them.
     */
    public void recordNodeData(@Nonnull Map<String, Object> nodeData) throws ProcessNodeExecutionException {
        nodeDataRecorder.record(nodeData);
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
    public interface NodeDataRecorder {
        void record(@Nonnull Map<String, Object> nodeData) throws ProcessNodeExecutionException;
    }
}
