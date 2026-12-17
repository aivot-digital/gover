package de.aivot.prosuna.backend.process.models.processContext;

import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.function.Consumer;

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
    private final Consumer<ProcessTaskExecutionStep> stepReporter;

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
        this(logger, thisNode, thisProcessInstance, thisTask, testClaim, currentProcessExecutionData,
                configurationOfExecutingNode, effectiveConfigurationValuesOfExecutingNode, step -> {});
    }

    public ProcessNodeExecutionInitContext(@Nonnull ProcessNodeExecutionLogger logger,
                                           @Nonnull ProcessNodeEntity thisNode,
                                           @Nonnull ProcessInstanceEntity thisProcessInstance,
                                           @Nonnull ProcessInstanceTaskEntity thisTask,
                                           @Nullable ProcessTestClaimEntity testClaim,
                                           @Nonnull ProcessExecutionData currentProcessExecutionData,
                                           @Nonnull NodeConfig configurationOfExecutingNode,
                                           @Nonnull EffectiveElementValues effectiveConfigurationValuesOfExecutingNode,
                                           @Nonnull Consumer<ProcessTaskExecutionStep> stepReporter) {
        super(logger, thisNode, thisProcessInstance, thisTask, testClaim);
        this.stepReporter = stepReporter;
        this.currentProcessExecutionData = currentProcessExecutionData;
        this.configurationOfExecutingNode = configurationOfExecutingNode;
        this.effectiveConfigurationValuesOfExecutingNode = effectiveConfigurationValuesOfExecutingNode;
    }

    /** Optional hint for the live history only. It never advances the process or writes an event log entry. */
    public void reportStep(@Nonnull ProcessTaskExecutionStep step) {
        stepReporter.accept(step);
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
}
