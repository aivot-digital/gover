package de.aivot.prosuna.backend.process.models.processContext;

import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Map;


public class ProcessNodeExecutionContextUICustomer<NodeConfig> extends ProcessNodeExecutionContextBase {
    @Nullable
    private final String identityId;

    @Nonnull
    private final NodeConfig configurationOfExecutingNode;

    @Nullable
    private final Map<String, List<String>> queryParameters;

    @Nullable
    private final IdentityData newIdentity;

    public ProcessNodeExecutionContextUICustomer(@Nonnull ProcessNodeExecutionLogger logger,
                                                 @Nonnull ProcessNodeEntity thisNode,
                                                 @Nonnull ProcessInstanceEntity thisProcessInstance,
                                                 @Nonnull ProcessInstanceTaskEntity thisTask,
                                                 @Nullable ProcessTestClaimEntity testClaim,
                                                 @Nullable String identityId,
                                                 @Nonnull NodeConfig configurationOfExecutingNode,
                                                 @Nullable Map<String, List<String>> queryParameters) {
        this(logger, thisNode, thisProcessInstance, thisTask, testClaim, identityId, configurationOfExecutingNode, queryParameters, null);
    }

    public ProcessNodeExecutionContextUICustomer(@Nonnull ProcessNodeExecutionLogger logger,
                                                 @Nonnull ProcessNodeEntity thisNode,
                                                 @Nonnull ProcessInstanceEntity thisProcessInstance,
                                                 @Nonnull ProcessInstanceTaskEntity thisTask,
                                                 @Nullable ProcessTestClaimEntity testClaim,
                                                 @Nullable String identityId,
                                                 @Nonnull NodeConfig configurationOfExecutingNode,
                                                 @Nullable Map<String, List<String>> queryParameters,
                                                 @Nullable IdentityData newIdentity) {
        super(logger, thisNode, thisProcessInstance, thisTask, testClaim);
        this.identityId = identityId;
        this.configurationOfExecutingNode = configurationOfExecutingNode;
        this.queryParameters = queryParameters;
        this.newIdentity = newIdentity;
    }

    @Nullable
    public String getIdentityId() {
        return identityId;
    }

    @Nonnull
    public NodeConfig getConfigurationOfExecutingNode() {
        return configurationOfExecutingNode;
    }

    @Nullable
    public Map<String, List<String>> getQueryParameters() {
        return queryParameters;
    }

    /**
     * The identity the participant has given for this task. The process instance does not hold it yet: the platform
     * stores it together with the result of the event. {@code null} if the view does not ask for a new identity.
     */
    @Nullable
    public IdentityData getNewIdentity() {
        return newIdentity;
    }
}
